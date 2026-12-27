package com.weavo.control.collection.application;

import com.weavo.control.project.domain.Project;
import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import java.sql.Timestamp;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 출처별 재확인 접수는 기존 승인 변경과 독립적이다. 이전 변경 종료가 확정된 뒤에만 분석을 시작한다. */
@Service
public class RecheckRequests {
  public sealed interface Result permits Accepted, Rejection {}

  public record Accepted(UUID jobId, UUID analysisId) implements Result {}

  public enum Rejection implements Result {
    PROJECT_NOT_FOUND,
    PROJECT_SOURCE_NOT_FOUND,
    INVALID_STATE
  }

  private final JdbcClient db;
  private final ObjectMapper json;
  private final int window;

  public RecheckRequests(
      JdbcClient db,
      ObjectMapper json,
      @Value("${weavo.analysis.start-window-seconds:600}") int window) {
    if (window <= 0) throw new IllegalArgumentException("Invalid analysis start window");
    this.db = db;
    this.json = json;
    this.window = window;
  }

  private record Input(
      UUID issue,
      String code,
      UUID collection,
      UUID change,
      UUID source,
      int navigation,
      String url,
      JsonNode candidate) {}

  @Transactional
  public Result request(UUID owner, UUID project, UUID link) {
    // 접수와 END 처리 모두 같은 프로젝트 행을 잠근다. 기존 변경의 current_job_id는 유지한다.
    if (db.sql("SELECT status FROM project WHERE project_id=? AND owner_id=? FOR UPDATE")
        .params(project, owner)
        .query(String.class)
        .optional()
        .filter(Project::isAccessible)
        .isEmpty()) return Rejection.PROJECT_NOT_FOUND;
    if (db.sql(
            "SELECT project_source_id FROM project_source WHERE project_id=? AND project_source_id=? FOR SHARE")
        .params(project, link)
        .query(UUID.class)
        .optional()
        .isEmpty()) return Rejection.PROJECT_SOURCE_NOT_FOUND;
    var active =
        db.sql(
                """
                SELECT j.job_id,j.analysis_id FROM job j JOIN job_project_result r USING(job_id)
                JOIN analysis a ON a.analysis_id=j.analysis_id
                WHERE j.project_id=? AND r.project_source_id=? AND j.job_type='ANALYSIS'
                  AND a.mode='RECHECK_SOURCE' AND a.project_id=j.project_id
                  AND (j.completed_at IS NULL OR EXISTS (SELECT 1 FROM approved_change c
                        WHERE c.analysis_id=a.analysis_id AND c.project_id=j.project_id AND c.end_confirmed_at IS NULL)
                    OR EXISTS(SELECT 1 FROM job child WHERE child.parent_job_id=j.job_id
                      AND child.project_id=j.project_id AND child.job_type='MANUAL' AND child.completed_at IS NULL))
                ORDER BY j.created_at DESC LIMIT 1
                """)
            .params(project, link)
            .query((r, n) -> new Accepted(r.getObject(1, UUID.class), r.getObject(2, UUID.class)))
            .optional();
    if (active.isPresent()) return active.get();
    var input = current(project, link);
    if (input == null) return Rejection.INVALID_STATE;
    var job = UUID.randomUUID();
    var analysis = UUID.randomUUID();
    db.sql(
            """
            INSERT INTO analysis(analysis_id,project_id,source_id,mode,current_revision,candidate_settings,status)
            VALUES(?,?,?,'RECHECK_SOURCE',1,CAST(? AS jsonb),'QUEUED')
            """)
        .params(analysis, project, input.source(), input.candidate().toString())
        .update();
    db.sql(
            """
            INSERT INTO job(job_id,project_id,source_id,analysis_id,job_type,status)
            VALUES(?,?,?,?,'ANALYSIS','QUEUED')
            """)
        .params(job, project, input.source(), analysis)
        .update();
    db.sql("INSERT INTO job_project_result(job_id,project_source_id,status) VALUES(?,?,'QUEUED')")
        .params(job, link)
        .update();
    db.sql(
            """
            INSERT INTO source_recheck(job_id,issue_id,change_job_id,source_id,navigation_revision)
            VALUES(?,?,?,?,?)
            """)
        .params(job, input.issue(), input.change(), input.source(), input.navigation())
        .update();
    resume(project);
    return new Accepted(job, analysis);
  }

  private Input current(UUID project, UUID link) {
    return db.sql(
            """
            SELECT i.issue_id,i.code,j.job_id,c.change_job_id,s.source_id,s.navigation_revision,
                   p.submitted_list_url,c.candidate_settings->'schema',cfg.value
            FROM project_source p JOIN shared_source s USING(source_id)
            JOIN LATERAL (
              SELECT * FROM source_issue WHERE project_id=p.project_id
                AND project_source_id=p.project_source_id AND resolved_at IS NULL
              ORDER BY occurred_at DESC,issue_id DESC LIMIT 1 FOR SHARE
            ) i ON true
            JOIN job j ON j.job_id::text=i.evidence->>'collection_job_id' AND j.source_id=s.source_id
            JOIN job_project_result r ON r.job_id=j.job_id AND r.project_source_id=p.project_source_id
            JOIN approved_change c ON c.project_id=p.project_id
            JOIN LATERAL jsonb_array_elements(c.candidate_settings->'source_configs') cfg
              ON cfg.value->>'project_source_id'=p.project_source_id::text
              AND cfg.value->>'connector_revision'=p.connector_revision::text
            WHERE p.project_id=? AND p.project_source_id=? AND s.status='ACTIVE'
              AND p.status IN ('APPLYING','ACTIVE','NEEDS_REVIEW')
              AND i.recheck_allowed AND i.code IN ('EMPTY_LIST','EMPTY_EXTRACTION')
              AND j.job_type='COLLECTION' AND jsonb_typeof(c.candidate_settings->'schema')='object'
              AND ((j.parent_job_id IS NOT NULL AND c.change_job_id=j.parent_job_id)
                   OR (j.parent_job_id IS NULL AND c.end_confirmed_at IS NOT NULL))
            ORDER BY c.end_confirmed_at DESC LIMIT 1 FOR SHARE OF s,p
            """)
        .params(project, link)
        .query((r, n) -> {
          var candidate = json.createObjectNode();
          candidate.set("schema", json.readTree(r.getString(8)));
          candidate.putArray("source_configs").add(json.readTree(r.getString(9)));
          candidate.putArray("excluded_project_source_ids");
          candidate.putArray("candidate_mappings");
          return new Input(
              r.getObject(1, UUID.class),
              r.getString(2),
              r.getObject(3, UUID.class),
              r.getObject(4, UUID.class),
              r.getObject(5, UUID.class),
              r.getInt(6),
              r.getString(7),
              candidate);
        })
        .optional()
        .orElse(null);
  }

  private record Pending(
      UUID job,
      UUID analysis,
      UUID link,
      UUID issue,
      UUID change,
      UUID source,
      int navigation,
      JsonNode candidate) {}

  @Transactional(propagation = Propagation.MANDATORY)
  public void resume(UUID project) {
    var waiting =
        db.sql(
                """
                SELECT j.job_id,j.analysis_id,r.project_source_id,q.issue_id,q.change_job_id,q.source_id,
                       q.navigation_revision,a.candidate_settings
                FROM source_recheck q JOIN job j USING(job_id) JOIN job_project_result r USING(job_id)
                JOIN analysis a ON a.analysis_id=j.analysis_id
                WHERE j.project_id=? AND j.status='QUEUED' AND j.start_deadline IS NULL
                  AND NOT EXISTS(SELECT 1 FROM approved_change c WHERE c.project_id=j.project_id AND c.end_confirmed_at IS NULL)
                ORDER BY r.project_source_id FOR UPDATE OF j
                """)
            .param(project)
            .query((r, n) ->
                new Pending(
                    r.getObject(1, UUID.class),
                    r.getObject(2, UUID.class),
                    r.getObject(3, UUID.class),
                    r.getObject(4, UUID.class),
                    r.getObject(5, UUID.class),
                    r.getObject(6, UUID.class),
                    r.getInt(7),
                    json.readTree(r.getString(8))))
            .list();
    for (var request : waiting) {
      var input = current(project, request.link());
      if (input == null
          || !input.issue().equals(request.issue())
          || !input.change().equals(request.change())
          || !input.source().equals(request.source())
          || input.navigation() != request.navigation()
          || !input.candidate().equals(request.candidate())) {
        db.sql("UPDATE job SET status='CANCELLED',completed_at=clock_timestamp() WHERE job_id=?")
            .param(request.job())
            .update();
        db.sql(
                "UPDATE job_project_result SET status='CANCELLED',completed_at=clock_timestamp() WHERE job_id=?")
            .param(request.job())
            .update();
        db.sql("UPDATE analysis SET status='CANCELLED' WHERE analysis_id=?")
            .param(request.analysis())
            .update();
        continue;
      }
      enqueue(project, request, input);
    }
  }

  private void enqueue(UUID project, Pending request, Input input) {
    var payload =
        json.createObjectNode()
            .put("purpose", "RECHECK_SOURCE")
            .put("project_id", project.toString())
            .put("analysis_id", request.analysis().toString())
            .put("revision", 1)
            .put("max_duration_seconds", 300);
    payload
        .putArray("sources")
        .addObject()
        .put("source_id", input.source().toString())
        .put("project_source_id", request.link().toString())
        .put("url", input.url());
    payload.set("current_candidate", input.candidate());
    payload.putArray("recovery_baselines");
    payload.putArray("intermediate_refs");
    boolean shared = "EMPTY_LIST".equals(input.code());
    var failure =
        payload
            .putObject("failure_context")
            .put("source_job_id", input.collection().toString())
            .put("scope", shared ? "SOURCE" : "PROJECT_SOURCE")
            .put("source_id", input.source().toString());
    if (shared) failure.putNull("project_id").putNull("project_source_id");
    else
      failure
          .put("project_id", project.toString())
          .put("project_source_id", request.link().toString());
    failure.putArray("field_ids");
    failure
        .putObject("error")
        .put("code", input.code())
        .put("message", shared ? "목록 항목이 없습니다." : "정상 추출 결과가 없습니다.")
        .putObject("details");
    var now = db.sql("SELECT clock_timestamp()").query(Timestamp.class).single().toInstant();
    var deadline = now.plusSeconds(window);
    var command =
        new CommandEnvelope<>(
            1,
            "analysis.execute",
            request.job().toString(),
            null,
            now.toString(),
            deadline.toString(),
            payload);
    // 대기 시간을 실행 예산에서 빼지 않는다. 접수 시 만든 작업에 최초 발행 기한을 부여한다.
    db.sql("UPDATE job SET start_deadline=?,run_seconds=? WHERE job_id=?")
        .params(
            Timestamp.from(deadline), payload.get("max_duration_seconds").intValue(), request.job())
        .update();
    db.sql("UPDATE analysis SET status='RUNNING' WHERE analysis_id=?")
        .param(request.analysis())
        .update();
    db.sql(
            """
            INSERT INTO outbox(event_id,job_id,message_type,payload,worker_queue)
            VALUES(?,?,'analysis.execute',CAST(? AS jsonb),'analysis')
            """)
        .params(UUID.randomUUID(), request.job(), json.writeValueAsString(command))
        .update();
  }
}
