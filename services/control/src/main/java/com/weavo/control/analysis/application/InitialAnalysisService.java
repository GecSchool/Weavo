package com.weavo.control.analysis.application;

import com.weavo.control.job.application.JobLedger;
import com.weavo.control.project.domain.Project;
import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import java.sql.Timestamp;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class InitialAnalysisService {
  public sealed interface Result permits Accepted, InProgress, Rejection {}

  public record Accepted(UUID analysisId, UUID jobId) implements Result {}

  public record InProgress(UUID analysisId, UUID jobId) implements Result {}

  public enum Rejection implements Result {
    PROJECT_NOT_FOUND,
    INVALID_SOURCES,
    INVALID_STATE
  }

  private record LockedProject(String purpose, String status, UUID analysis, UUID job) {}

  private record Source(UUID projectSourceId, UUID sourceId, String url) {}

  private final JdbcClient db;
  private final JobLedger ledger;
  private final ObjectMapper json;
  private final int startWindowSeconds;

  public InitialAnalysisService(
      JdbcClient db,
      JobLedger ledger,
      ObjectMapper json,
      @Value("${weavo.analysis.start-window-seconds:600}") int startWindowSeconds) {
    if (startWindowSeconds <= 0)
      throw new IllegalArgumentException("Start window must be positive");
    this.db = db;
    this.ledger = ledger;
    this.json = json;
    this.startWindowSeconds = startWindowSeconds;
  }

  @Transactional
  public Result start(UUID owner, UUID projectId, Set<UUID> requested) {
    var locked =
        db.sql(
                """
                SELECT collection_purpose,status,current_analysis_id,current_job_id
                FROM project WHERE project_id=? AND owner_id=? FOR UPDATE
                """)
            .params(projectId, owner)
            .query((rs, n) ->
                new LockedProject(
                    rs.getString(1),
                    rs.getString(2),
                    rs.getObject(3, UUID.class),
                    rs.getObject(4, UUID.class)))
            .optional();
    if (locked.isEmpty() || !Project.isAccessible(locked.get().status()))
      return Rejection.PROJECT_NOT_FOUND;
    var project = locked.get();
    if (project.analysis() != null || project.job() != null || !project.status().equals("DRAFT")) {
      if (!project.status().equals("ANALYZING")
          || project.analysis() == null
          || project.job() == null) return Rejection.INVALID_STATE;
      var jobState =
          db.sql(
                  """
                  SELECT j.status FROM job j JOIN analysis a ON a.analysis_id=j.analysis_id
                  WHERE j.job_id=? AND j.project_id=? AND a.analysis_id=? AND a.project_id=j.project_id
                    AND a.mode='INITIAL' AND a.status='RUNNING' AND a.current_revision=1
                  """)
              .params(project.job(), projectId, project.analysis())
              .query(String.class)
              .optional();
      if (jobState.isEmpty()) return Rejection.INVALID_STATE;
      if (Set.of("RUNNING", "QUEUED").contains(jobState.get())) {
        var originals =
            db.sql(
                    """
                    SELECT (s->>'project_source_id')::uuid FROM outbox o,
                      jsonb_array_elements(o.payload->'payload'->'sources') s
                    WHERE o.job_id=? AND o.message_type='analysis.execute' AND o.payload->'payload'->>'purpose'='INITIAL'
                    """)
                .param(project.job())
                .query(UUID.class)
                .list();
        return requested.equals(Set.copyOf(originals))
            ? new Accepted(project.analysis(), project.job())
            : new InProgress(project.analysis(), project.job());
      }
      // An expired, never-completed initial job can be replaced. Preserve its analysis history.
      if (!jobState.get().equals("FAILED")) return Rejection.INVALID_STATE;
    }
    if (requested.isEmpty()) return Rejection.INVALID_SOURCES;
    var sources =
        db.sql(
                """
                SELECT project_source_id,source_id,submitted_list_url FROM project_source
                WHERE project_id=:project AND project_source_id IN (:ids) AND status='PENDING'
                ORDER BY project_source_id FOR SHARE
                """)
            .param("project", projectId)
            .param("ids", requested)
            .query((rs, n) ->
                new Source(
                    rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3)))
            .list();
    if (sources.size() != requested.size()) return Rejection.INVALID_SOURCES;
    if (project.analysis() != null)
      db.sql("UPDATE analysis SET status='FAILED' WHERE analysis_id=?")
          .param(project.analysis())
          .update();
    var analysis = UUID.randomUUID();
    var job = UUID.randomUUID();
    db.sql(
            "INSERT INTO analysis(analysis_id,project_id,mode,current_revision,status) VALUES (?,?,'INITIAL',1,'RUNNING')")
        .params(analysis, projectId)
        .update();
    var payload =
        json.createObjectNode()
            .put("analysis_id", analysis.toString())
            .put("project_id", projectId.toString())
            .put("purpose", "INITIAL")
            .put("revision", 1)
            .put("collection_purpose", project.purpose())
            .put("max_duration_seconds", 300);
    payload.set("sources", json.valueToTree(sources));
    payload.putNull("current_candidate");
    payload.putArray("recovery_baselines");
    payload.putNull("failure_context");
    payload.putArray("intermediate_refs");
    var now = db.sql("SELECT clock_timestamp()").query(Timestamp.class).single().toInstant();
    ledger.enqueue(
        projectId,
        null,
        analysis,
        new CommandEnvelope<>(
            1,
            "analysis.execute",
            job.toString(),
            null,
            now.toString(),
            now.plusSeconds(startWindowSeconds).toString(),
            payload));
    db.sql(
            "UPDATE project SET status='ANALYZING',current_analysis_id=?,current_job_id=? WHERE project_id=?")
        .params(analysis, job, projectId)
        .update();
    return new Accepted(analysis, job);
  }
}
