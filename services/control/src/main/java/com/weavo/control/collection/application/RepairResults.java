package com.weavo.control.collection.application;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.worker.infrastructure.messaging.AnalysisResultValidation;
import com.weavo.worker.infrastructure.messaging.MessageValidation;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class RepairResults {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final ManualExecution execution;
  private final RepairValidation validation;
  private final PendingRepairInputs changes;
  private final TransactionTemplate tx;
  private final String bucket;

  public RepairResults(
      JdbcClient db,
      ObjectMapper json,
      ManualExecution execution,
      RepairValidation validation,
      PendingRepairInputs changes,
      TransactionTemplate tx,
      @Value("${weavo.aws.bucket:${WEAVO_S3_BUCKET:weavo-local-artifacts}}") String bucket) {
    this.db = db;
    this.json = json;
    this.execution = execution;
    this.validation = validation;
    this.changes = changes;
    this.tx = tx;
    this.bucket = bucket;
  }

  private record Event(UUID id, UUID job, UUID analysis, UUID attempt, JsonNode payload) {}

  private record Work(UUID source, JsonNode request, UUID change) {}

  public Outcome receive(JsonNode envelope) {
    var result = envelope.path("payload");
    if (!"analysis.completed".equals(envelope.path("event_type").asString(""))
        || !Set.of("REPAIR_NAVIGATION", "REPAIR_CONNECTOR")
            .contains(result.path("purpose").asString(""))) return Outcome.UNHANDLED;
    MessageValidation.eventType(envelope);
    AnalysisResultValidation.analysisCompleted(result, "$.payload");
    var event =
        new Event(
            id(envelope, "event_id"),
            id(envelope, "job_id"),
            id(result, "analysis_id"),
            id(result, "attempt_id"),
            result);
    var work = current(event, false);
    if (work == null) return absent(event);
    var targets = new HashMap<UUID, JsonNode>();
    for (var target : work.request().get("recovery_baselines")) {
      targets.put(id(target, "project_source_id"), target);
    }
    var rows = new HashMap<UUID, JsonNode>();
    for (var row : result.get("source_results")) {
      var link = id(row, "project_source_id");
      if (!targets.containsKey(link) || rows.put(link, row) != null) return Outcome.STALE;
    }

    // 샘플을 읽는 동안 DB 행 잠금을 잡지 않는다. 전송 장애는 이벤트를 다시 받을 수 있게 전파한다.
    var verdict = validation.inspect(event.job(), work.request(), result);
    return tx.execute(t -> {
      execution.lock(work.source());
      var locked = current(event, true);
      if (locked == null) return absent(event);
      if (!work.equals(locked)) return Outcome.STALE;
      boolean active =
          work.change() == null
              ? currentTargets(work, targets)
              : changes.current(work.source(), work.change(), event.job(), work.request());
      return accept(event, targets.keySet(), rows, verdict, active);
    });
  }

  private static UUID id(JsonNode value, String field) {
    return UUID.fromString(value.get(field).stringValue());
  }

  private Outcome absent(Event event) {
    boolean accepted =
        db.sql("SELECT EXISTS(SELECT 1 FROM job WHERE job_id=? AND accepted_event_id IS NOT NULL)")
            .param(event.job())
            .query(Boolean.class)
            .single();
    return accepted ? Outcome.DUPLICATE : Outcome.STALE;
  }

  private Work current(Event event, boolean lock) {
    String sql =
        """
        SELECT j.source_id, o.payload->'payload', d.change_job_id
        FROM job j JOIN source_repair d ON d.analysis_job_id=j.job_id AND d.source_id=j.source_id
        JOIN analysis a ON a.analysis_id=j.analysis_id AND a.source_id=j.source_id
        JOIN outbox o ON o.job_id=j.job_id AND o.message_type='analysis.execute' AND o.worker_queue='analysis'
        CROSS JOIN (SELECT CAST(? AS jsonb) AS result) incoming
        WHERE j.job_id=? AND j.job_type='ANALYSIS' AND j.analysis_id=? AND j.active_attempt_id=?
          AND j.status='RUNNING' AND j.accepted_event_id IS NULL AND d.status='ANALYZING'
          AND j.lease_expires_at>clock_timestamp() AND j.run_deadline>clock_timestamp()
          AND a.status='RUNNING' AND a.current_revision=1 AND a.mode=result->>'purpose'
          AND j.project_id IS NOT DISTINCT FROM a.project_id
          AND a.project_id::text IS NOT DISTINCT FROM result->>'project_id'
          AND o.payload->>'job_id'=j.job_id::text
          AND o.payload->'payload'->>'analysis_id'=j.analysis_id::text
          AND o.payload->'payload'->'project_id'=result->'project_id'
          AND o.payload->'payload'->'revision'=result->'revision'
          AND o.payload->'payload'->>'purpose'=a.mode
          AND o.payload->'payload'->'current_candidate'=a.candidate_settings
          AND o.payload->'payload'->'failure_context'->>'source_id'=j.source_id::text
          AND o.payload->'payload'->'failure_context'->>'source_job_id'=d.source_job_id::text
        """;
    return db.sql(sql + (lock ? " FOR UPDATE OF j,d,a" : ""))
        .params(event.payload().toString(), event.job(), event.analysis(), event.attempt())
        .query((r, n) ->
            new Work(
                r.getObject(1, UUID.class),
                json.readTree(r.getString(2)),
                r.getObject(3, UUID.class)))
        .optional()
        .orElse(null);
  }

  private boolean currentTargets(Work work, Map<UUID, JsonNode> targets) {
    var links =
        db.sql(
                """
                SELECT s.project_source_id,s.project_id,s.connector_revision,
                       NOT EXISTS (SELECT 1 FROM approved_change c WHERE c.project_id=p.project_id
                                   AND c.end_confirmed_at IS NULL)
                FROM shared_source sh JOIN project_source s USING(source_id)
                JOIN project p USING(project_id)
                JOIN source_repair d ON d.source_id=sh.source_id AND d.navigation_revision=sh.navigation_revision
                JOIN job j ON j.job_id=d.analysis_job_id
                JOIN source_issue i ON i.issue_id=d.issue_id AND i.resolved_at IS NULL
                  AND i.evidence->>'collection_job_id'=d.collection_job_id::text
                  AND i.evidence->>'source_job_id'=d.source_job_id::text
                WHERE sh.source_id=? AND j.analysis_id=? AND sh.status='ACTIVE' AND s.status='ACTIVE'
                  AND (d.project_source_id IS NULL OR d.project_source_id=s.project_source_id)
                  AND p.status NOT IN ('DELETING','DELETE_FAILED')
                ORDER BY s.project_source_id FOR SHARE OF i,s,p
                """)
            .params(work.source(), id(work.request(), "analysis_id"))
            .query((r, n) -> {
              var target = targets.get(r.getObject(1, UUID.class));
              return target != null
                  && id(target, "project_id").equals(r.getObject(2, UUID.class))
                  && target.get("connector_revision").intValue() == r.getInt(3)
                  && r.getBoolean(4);
            })
            .list();
    return links.size() == targets.size() && !links.contains(false);
  }

  private Outcome accept(
      Event event,
      Set<UUID> links,
      Map<UUID, JsonNode> rows,
      RepairValidation.Verdict verdict,
      boolean active) {
    String state = active ? verdict.status() : "STALE";
    boolean candidate = "VERIFIED".equals(state) || "APPROVAL_REQUIRED".equals(state);
    String status = !active ? "CANCELLED" : candidate ? "SUCCEEDED" : "FAILED";
    var ref =
        json.createObjectNode()
            .put("bucket", bucket)
            .put(
                "key",
                "analysis/"
                    + event.analysis()
                    + "/jobs/"
                    + event.job()
                    + "/attempts/"
                    + event.attempt()
                    + "/result.json");
    int changed =
        db.sql(
                """
                UPDATE job SET status=?,completed_at=clock_timestamp(),accepted_event_id=?,
                  accepted_result_ref=CAST(? AS jsonb),lease_expires_at=NULL
                WHERE job_id=? AND active_attempt_id=? AND lease_expires_at>clock_timestamp()
                  AND run_deadline>clock_timestamp() AND accepted_event_id IS NULL
                  AND NOT EXISTS(SELECT 1 FROM received_event WHERE event_id=?)
                """)
            .params(status, event.id(), ref.toString(), event.job(), event.attempt(), event.id())
            .update();
    if (changed == 0) return Outcome.STALE;
    db.sql("INSERT INTO received_event(event_id,job_id,attempt_id) VALUES(?,?,?)")
        .params(event.id(), event.job(), event.attempt())
        .update();
    db.sql(
            """
            UPDATE analysis SET status=?,candidate_settings=CAST(? AS jsonb) WHERE analysis_id=?
            """)
        .params(
            candidate ? "READY" : status,
            candidate ? event.payload().get("candidate").toString() : null,
            event.analysis())
        .update();
    db.sql("UPDATE source_repair SET status=? WHERE analysis_job_id=?")
        .params(state, event.job())
        .update();
    for (var link : links) {
      var marked = active && verdict.reviews().contains(link);
      var row = rows.get(link);
      var error = problem(state, marked, row);
      var sample = (candidate || marked) ? row.get("sample_ref").toString() : null;
      db.sql(
              """
              UPDATE job_project_result SET status=?,completed_at=clock_timestamp(),error=CAST(? AS jsonb)
              WHERE job_id=? AND project_source_id=?
              """)
          .params(status, error, event.job(), link)
          .update();
      if (!active) continue;
      db.sql(
              """
              INSERT INTO source_validation(analysis_id,candidate_revision,project_source_id,validation_status,
                sample_ref,sample_revision,result_status,result_error,result_job_id,result_attempt_id)
              VALUES(?,1,?,?,CAST(? AS jsonb),?,?,CAST(? AS jsonb),?,?)
              """)
          .params(
              event.analysis(),
              link,
              candidate ? "PASSED" : marked ? "FAILED" : "UNVERIFIABLE",
              sample,
              sample == null ? null : 1,
              status,
              error,
              event.job(),
              event.attempt())
          .update();
    }
    return active ? Outcome.ACCEPTED : Outcome.STALE;
  }

  private String problem(String state, boolean review, JsonNode row) {
    if ("VERIFIED".equals(state) || "STALE".equals(state)) return null;
    String code = "VALIDATION_FAILED";
    String message = "기존 규칙으로 자동 복구할 수 없습니다.";
    if (review) {
      boolean approval = "APPROVAL_REQUIRED".equals(state);
      code = approval ? "SCHEMA_APPROVAL_REQUIRED" : "PROJECT_SCHEMA_REVIEW_REQUIRED";
      message = approval ? "스키마 변경에 사용자 승인이 필요합니다." : "이 연결의 스키마 검토가 필요합니다.";
    }
    var error = json.createObjectNode().put("code", code).put("message", message);
    var details = error.putObject("details");
    if (review && "PROJECT_REVIEW".equals(state)) {
      var observed = row.get("error").get("details");
      for (var key : java.util.List.of("field_id", "observed_reason"))
        details.set(key, observed.get(key));
    }
    return error.toString();
  }
}
