package com.weavo.control.project.application;

import static com.weavo.control.analysis.application.InitialAnalysisResults.Outcome.*;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import com.weavo.worker.infrastructure.messaging.MessageValidation;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class ProjectDeletions {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final int window;
  private final ArtifactRetirements artifacts;

  public ProjectDeletions(
      JdbcClient db,
      ObjectMapper json,
      ArtifactRetirements artifacts,
      @Value("${weavo.ingestion.start-window-seconds:600}") int window) {
    this.db = db;
    this.json = json;
    this.artifacts = artifacts;
    this.window = window;
  }

  @Transactional
  public Optional<UUID> delete(UUID owner, UUID project) {
    return lockOwned(owner, project).map(status -> enqueue(project, null));
  }

  @Transactional
  public UUID withdraw(UUID owner) {
    db.sql("SELECT pg_advisory_xact_lock(hashtextextended(?,0))")
        .param("account-deletion:" + owner)
        .query((r, n) -> true)
        .single();
    var cleanup =
        db.sql("SELECT job_id FROM account_deletion WHERE owner_id=?")
            .param(owner)
            .query(UUID.class)
            .optional();
    if (cleanup.isPresent()) return cleanup.get();
    var parent = UUID.randomUUID();
    db.sql(
            "INSERT INTO job(job_id,job_type,status,started_at) VALUES(?,'ACCOUNT_DELETE','RUNNING',clock_timestamp())")
        .param(parent)
        .update();
    db.sql("INSERT INTO account_deletion(owner_id,job_id) VALUES(?,?)")
        .params(owner, parent)
        .update();
    var projects =
        db.sql("SELECT project_id FROM project WHERE owner_id=? ORDER BY project_id FOR UPDATE")
            .param(owner)
            .query(UUID.class)
            .list();
    for (var project : projects) {
      enqueue(project, parent);
      db.sql("INSERT INTO account_deletion_project(account_job_id,project_id) VALUES(?,?)")
          .params(parent, project)
          .update();
    }
    settle(parent);
    return parent;
  }

  private Optional<String> lockOwned(UUID owner, UUID project) {
    return db.sql("SELECT status FROM project WHERE project_id=? AND owner_id=? FOR UPDATE")
        .params(project, owner)
        .query(String.class)
        .optional();
  }

  private UUID enqueue(UUID project, UUID parent) {
    var existing =
        db.sql(
                """
                SELECT d.job_id FROM project_deletion d JOIN job j USING(job_id)
                WHERE d.project_id=? AND j.status IN ('QUEUED','RUNNING','SUCCEEDED')
                """)
            .param(project)
            .query(UUID.class)
            .optional();
    if (existing.isPresent()) return existing.get();
    var job = UUID.randomUUID();
    db.sql("UPDATE project SET status='DELETING',current_job_id=? WHERE project_id=?")
        .params(job, project)
        .update();
    db.sql(
            """
            UPDATE job SET status='CANCELLED',completed_at=clock_timestamp(),lease_expires_at=NULL
            WHERE project_id=? AND status IN ('QUEUED','RUNNING') AND job_type<>'PROJECT_DELETE'
            """)
        .param(project)
        .update();
    db.sql(
            "UPDATE analysis SET status='CANCELLED' WHERE project_id=? AND status IN ('RUNNING','READY','FAILED')")
        .param(project)
        .update();
    var now = db.sql("SELECT clock_timestamp()").query(Timestamp.class).single().toInstant();
    var command =
        new CommandEnvelope<>(
            1,
            "project-data.delete",
            job.toString(),
            parent == null ? null : parent.toString(),
            now.toString(),
            now.plusSeconds(window).toString(),
            json.createObjectNode().put("project_id", project.toString()));
    db.sql(
            "INSERT INTO job(job_id,parent_job_id,project_id,job_type,status) VALUES(?,?,?,'PROJECT_DELETE','QUEUED')")
        .params(job, parent, project)
        .update();
    db.sql(
            """
            INSERT INTO project_deletion(project_id,job_id) VALUES(?,?)
            ON CONFLICT(project_id) DO UPDATE SET job_id=excluded.job_id,finished_at=NULL
            """)
        .params(project, job)
        .update();
    db.sql(
            "INSERT INTO outbox(event_id,job_id,message_type,payload,worker_queue) VALUES(?,?,'project-data.delete',CAST(? AS jsonb),'ingestion')")
        .params(UUID.randomUUID(), job, json.writeValueAsString(command))
        .update();
    return job;
  }

  @Transactional
  public Outcome receive(JsonNode envelope) {
    if (!"project-data.deleted".equals(envelope.path("event_type").asText(""))) return UNHANDLED;
    MessageValidation.eventType(envelope);
    var data = envelope.path("payload");
    var project = UUID.fromString(data.path("project_id").stringValue());
    var job = UUID.fromString(envelope.path("job_id").stringValue());
    var event = UUID.fromString(envelope.path("event_id").stringValue());
    // Serialize a result and a repeated deletion request with the project lock.
    db.sql("SELECT project_id FROM project WHERE project_id=? FOR UPDATE")
        .param(project)
        .query(UUID.class)
        .optional();
    var status =
        db.sql(
                """
                SELECT CASE WHEN j.accepted_event_id IS NULL THEN j.status ELSE 'ADOPTED' END FROM project_deletion d JOIN job j USING(job_id)
                WHERE d.project_id=? AND d.job_id=? FOR UPDATE OF d,j
                """)
            .params(project, job)
            .query(String.class)
            .optional()
            .orElse(null);
    if (status == null) return STALE;
    if (List.of("SUCCEEDED", "FAILED", "ADOPTED").contains(status)) return DUPLICATE;
    var reported = data.path("status").asText("");
    boolean success = reported.equals("SUCCEEDED");
    if (success && !data.path("error").isNull()) return STALE;
    if (!success) {
      if (!reported.equals("FAILED")) return STALE;
      MessageValidation.messageError(data.path("error"), "$.payload.error", false);
    }
    if (db.sql("INSERT INTO received_event(event_id,job_id) VALUES(?,?) ON CONFLICT DO NOTHING")
            .params(event, job)
            .update()
        == 0) return DUPLICATE;
    db.sql(
            """
            UPDATE job SET status=?,accepted_event_id=?,ingestion_result=CAST(? AS jsonb),completed_at=clock_timestamp() WHERE job_id=?
            """)
        .params(reported, event, data.toString(), job)
        .update();
    if (success) {
      artifacts.project(project, job);
      // The result has been durably received. Until artifact retirement finishes the project stays
      // inaccessible.
      db.sql(
              "UPDATE outbox SET worker_queue=NULL WHERE job_id=? AND message_type='project-data.delete'")
          .param(job)
          .update();
      db.sql("UPDATE job SET status='RUNNING',completed_at=NULL WHERE job_id=?")
          .param(job)
          .update();
      finishArtifactDeletion(job);
    } else {
      db.sql("UPDATE project SET status='DELETE_FAILED' WHERE project_id=? AND current_job_id=?")
          .params(project, job)
          .update();
      settleAccounts(project);
    }
    return ACCEPTED;
  }

  @Transactional
  public void finishReadyArtifactDeletions() {
    db.sql(
            """
            SELECT p.project_id,d.job_id FROM project_deletion d JOIN project p USING(project_id)
            JOIN job j ON j.job_id=d.job_id
            WHERE p.status='DELETING' AND j.ingestion_result->>'status'='SUCCEEDED'
              AND NOT EXISTS(SELECT 1 FROM project_artifact_cleanup c WHERE c.cleanup_job_id=d.job_id AND c.completed_at IS NULL)
            ORDER BY p.project_id LIMIT 8 FOR UPDATE OF p SKIP LOCKED
            """)
        .query((r, n) -> Map.entry(r.getObject(1, UUID.class), r.getObject(2, UUID.class)))
        .list()
        .forEach(entry -> finish(entry.getKey(), entry.getValue()));
  }

  @Transactional
  public void finishArtifactDeletion(UUID job) {
    var project =
        db.sql(
                """
                SELECT p.project_id FROM project_deletion d JOIN project p USING(project_id) JOIN job j ON j.job_id=d.job_id
                WHERE d.job_id=? AND p.status='DELETING' AND j.ingestion_result->>'status'='SUCCEEDED'
                  AND NOT EXISTS(SELECT 1 FROM project_artifact_cleanup c WHERE c.cleanup_job_id=d.job_id AND c.completed_at IS NULL)
                FOR UPDATE OF p
                """)
            .param(job)
            .query(UUID.class)
            .optional()
            .orElse(null);
    if (project != null) finish(project, job);
  }

  private void finish(UUID project, UUID job) {
    purgeProject(project);
    db.sql("UPDATE project_deletion SET finished_at=clock_timestamp() WHERE project_id=?")
        .param(project)
        .update();
    db.sql("UPDATE job SET status='SUCCEEDED',completed_at=clock_timestamp() WHERE job_id=?")
        .param(job)
        .update();
    settleAccounts(project);
  }

  private void settleAccounts(UUID project) {
    db.sql(
            "SELECT account_job_id FROM account_deletion_project WHERE project_id=? ORDER BY account_job_id")
        .param(project)
        .query(UUID.class)
        .list()
        .forEach(this::settle);
  }

  private void settle(UUID parent) {
    db.sql("SELECT job_id FROM account_deletion WHERE job_id=? FOR UPDATE")
        .param(parent)
        .query(UUID.class)
        .single();
    var states =
        db.sql(
                """
                SELECT j.status FROM account_deletion_project ap JOIN project_deletion p USING(project_id) JOIN job j USING(job_id)
                WHERE ap.account_job_id=?
                """)
            .param(parent)
            .query(String.class)
            .list();
    if (states.stream().anyMatch(status -> !List.of("SUCCEEDED", "FAILED").contains(status)))
      return;
    db.sql(
            "UPDATE job SET status=?,completed_at=clock_timestamp() WHERE job_id=? AND status='RUNNING'")
        .params(states.contains("FAILED") ? "FAILED" : "SUCCEEDED", parent)
        .update();
    db.sql(
            "UPDATE account_deletion SET notify_after=clock_timestamp() WHERE job_id=? AND notify_after IS NULL AND notified_at IS NULL")
        .param(parent)
        .update();
  }

  private void purgeProject(UUID project) {
    // Jobs and their receipt identities remain available for redelivery. Project-owned rows do not.
    for (String sql :
        List.of(
            "DELETE FROM source_recheck WHERE issue_id IN (SELECT issue_id FROM source_issue WHERE project_id=?)",
            "DELETE FROM source_repair WHERE issue_id IN (SELECT issue_id FROM source_issue WHERE project_id=?)",
            "DELETE FROM source_issue WHERE project_id=?",
            "DELETE FROM pending_connector WHERE change_job_id IN (SELECT change_job_id FROM approved_change WHERE project_id=?)",
            "DELETE FROM revision_preparation WHERE change_job_id IN (SELECT change_job_id FROM approved_change WHERE project_id=?)",
            "DELETE FROM approved_change WHERE project_id=?",
            "DELETE FROM project_schema_review_candidate WHERE project_id=?",
            "DELETE FROM revision_candidate_baseline WHERE analysis_id IN (SELECT analysis_id FROM analysis WHERE project_id=?)",
            "DELETE FROM source_removal_candidate WHERE analysis_id IN (SELECT analysis_id FROM analysis WHERE project_id=?)",
            "DELETE FROM source_validation WHERE analysis_id IN (SELECT analysis_id FROM analysis WHERE project_id=?)",
            "DELETE FROM source_validation WHERE project_source_id IN (SELECT project_source_id FROM project_source WHERE project_id=?)",
            "DELETE FROM analysis WHERE project_id=?",
            "DELETE FROM field_connector WHERE project_source_id IN (SELECT project_source_id FROM project_source WHERE project_id=?)",
            "DELETE FROM project_source WHERE project_id=?",
            "DELETE FROM project_creation WHERE project_id=?",
            "DELETE FROM project WHERE project_id=?")) db.sql(sql).param(project).update();
  }
}
