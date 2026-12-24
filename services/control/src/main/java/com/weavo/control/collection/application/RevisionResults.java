package com.weavo.control.collection.application;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.worker.infrastructure.messaging.MessageValidation;
import java.util.HashSet;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class RevisionResults {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final RevisionSwitch revisions;
  private final RevisionFinish finish;
  private final RecheckRequests rechecks;

  public RevisionResults(
      JdbcClient db,
      ObjectMapper json,
      RevisionSwitch revisions,
      RevisionFinish finish,
      RecheckRequests rechecks) {
    this.db = db;
    this.json = json;
    this.revisions = revisions;
    this.finish = finish;
    this.rechecks = rechecks;
  }

  private record Work(
      UUID change,
      UUID project,
      UUID analysis,
      UUID apply,
      UUID end,
      String state,
      boolean accepted,
      boolean current,
      JsonNode request) {}

  @Transactional
  public Outcome receive(JsonNode event) {
    if (!"dataset.applied".equals(event.path("event_type").asString(""))) return Outcome.UNHANDLED;
    var result = event.path("payload");
    var op = result.path("operation");
    if (!op.isMissingNode()
        && !"REPLACE".equals(op.asString(""))
        && !"END_CHANGE".equals(op.asString(""))) return Outcome.UNHANDLED;
    MessageValidation.eventType(event);
    var job = UUID.fromString(event.get("job_id").stringValue());
    var id = UUID.fromString(event.get("event_id").stringValue());
    var work = lock(job);
    if (work == null) return Outcome.UNHANDLED;
    if (work.accepted()) return Outcome.DUPLICATE;
    if (!work.current()
        || !work.project().toString().equals(result.path("project_id").asString(""))
        || !work.change().toString().equals(result.path("change_job_id").asString("")))
      return Outcome.STALE;
    boolean replace = "REPLACE".equals(work.request().get("operation").stringValue());
    if (!work.request().get("operation").equals(op) && !(replace && op.isMissingNode()))
      return Outcome.STALE;
    boolean success = "SUCCEEDED".equals(result.path("status").asString(""));
    if (success) {
      if (!result.path("error").isNull() || !positive(result.path("dataset_revision")))
        return Outcome.STALE;
    } else {
      if (!"FAILED".equals(result.path("status").asString(""))) return Outcome.STALE;
      MessageValidation.messageError(result.get("error"), "$.payload.error", false);
      if (result.path("error").path("retryable").asBoolean(false)) return Outcome.UNHANDLED;
    }

    boolean applied =
        !success
            && !replace
            && "ALREADY_APPLIED".equals(result.path("error").path("code").asString(""));
    if (replace) {
      if (!job.equals(work.apply()) || !"REPLACING".equals(work.state())) return Outcome.STALE;
      if (success && !matches(work.request(), result)) return Outcome.STALE;
      if (!success
          && !work.request().path("expected_schema_version").equals(result.get("schema_version")))
        return Outcome.STALE;
    } else if (applied) {
      if (!"ABANDONED".equals(work.request().path("disposition").asString(""))
          || work.apply() == null
          || !work.apply()
              .toString()
              .equals(result.path("error").path("details").path("applied_job_id").asString("")))
        return Outcome.STALE;
      if (!job.equals(work.end()) && !adopted(work)) return Outcome.STALE;
    } else if (!success
        || !job.equals(work.end())
        || !"ENDING".equals(work.state())
        || !closed(work, result)) {
      return Outcome.STALE;
    }
    if (db.sql("INSERT INTO received_event(event_id,job_id) VALUES(?,?) ON CONFLICT DO NOTHING")
            .params(id, job)
            .update()
        == 0) return Outcome.DUPLICATE;
    db.sql(
            """
            UPDATE job SET status=?,completed_at=clock_timestamp(),accepted_event_id=?,
              ingestion_result=CAST(? AS jsonb) WHERE job_id=?
            """)
        .params(success ? "SUCCEEDED" : "FAILED", id, result.toString(), job)
        .update();
    if (replace) {
      if (success) revisions.activate(work.change(), work.project(), work.request());
      end(work, success);
    } else if (applied) {
      reconcile(work, job);
    } else {
      close(work, result.get("replace_committed").booleanValue());
    }
    return Outcome.ACCEPTED;
  }

  private Work lock(UUID job) {
    return db.sql(
            """
            SELECT a.change_job_id,a.project_id,a.analysis_id,v.apply_job_id,v.end_job_id,v.status,
                j.accepted_event_id IS NOT NULL,
                (a.end_confirmed_at IS NULL AND p.current_job_id=a.change_job_id
                  AND p.current_analysis_id=a.analysis_id AND p.status='APPLYING'
                  AND parent.status='RUNNING' AND j.status='QUEUED'),
                o.payload->'payload'
            FROM job j JOIN job parent ON parent.job_id=j.parent_job_id
            JOIN approved_change a ON a.change_job_id=parent.job_id
            JOIN revision_preparation v ON v.change_job_id=a.change_job_id
            JOIN project p ON p.project_id=a.project_id
            JOIN analysis x ON x.analysis_id=a.analysis_id AND x.mode='SCHEMA_REVISION'
            JOIN outbox o ON o.job_id=j.job_id AND o.message_type='dataset.apply' AND o.worker_queue='ingestion'
            WHERE j.job_id=? AND j.job_type='DATASET_APPLY' AND parent.job_type='CHANGE'
              AND j.project_id=a.project_id AND j.analysis_id=a.analysis_id
              AND parent.project_id=a.project_id AND parent.analysis_id=a.analysis_id
              AND o.payload->>'job_id'=j.job_id::text AND o.payload->>'parent_job_id'=a.change_job_id::text
              AND o.payload->'payload'->>'operation' IN ('REPLACE','END_CHANGE')
              AND o.payload->'payload'->>'change_job_id'=a.change_job_id::text
              AND o.payload->'payload'->>'project_id'=a.project_id::text
            FOR UPDATE OF p,a,v,parent,j
            """)
        .param(job)
        .query((r, n) ->
            new Work(
                r.getObject(1, UUID.class),
                r.getObject(2, UUID.class),
                r.getObject(3, UUID.class),
                r.getObject(4, UUID.class),
                r.getObject(5, UUID.class),
                r.getString(6),
                r.getBoolean(7),
                r.getBoolean(8),
                json.readTree(r.getString(9))))
        .optional()
        .orElse(null);
  }

  private static boolean positive(JsonNode n) {
    return n.isIntegralNumber() && n.canConvertToLong() && n.longValue() > 0;
  }

  private static boolean matches(JsonNode request, JsonNode result) {
    if (!request.get("target_schema_version").equals(result.get("schema_version"))) return false;
    var expected = request.path("final_project_source_ids");
    var active = result.path("active_project_source_ids");
    if (!active.isArray() || active.isEmpty() || expected.size() != active.size()) return false;
    var ids = new HashSet<JsonNode>();
    for (var row : expected) ids.add(row);
    for (var row : active) if (!ids.remove(row)) return false;
    return ids.isEmpty();
  }

  private boolean adopted(Work work) {
    if (work.apply() == null) return false;
    return db.sql(
            """
            SELECT EXISTS(SELECT 1 FROM job j JOIN outbox o USING(job_id)
             WHERE j.job_id=? AND j.parent_job_id=? AND j.status='SUCCEEDED' AND j.accepted_event_id IS NOT NULL
               AND j.project_id=? AND o.message_type='dataset.apply' AND o.payload->'payload'->>'operation'='REPLACE'
               AND j.ingestion_result->'schema_version'=o.payload->'payload'->'target_schema_version'
               AND j.ingestion_result->>'status'='SUCCEEDED'
               AND j.ingestion_result->>'change_job_id'=j.parent_job_id::text)
            """)
        .params(work.apply(), work.change(), work.project())
        .query(Boolean.class)
        .single();
  }

  private boolean closed(Work work, JsonNode result) {
    var disposition = work.request().get("disposition");
    var appends = result.path("committed_appends");
    var deletions = result.path("committed_deletions");
    boolean completed = "COMPLETED".equals(disposition.asString(""));
    return (completed || "ABANDONED".equals(disposition.asString("")))
        && disposition.equals(result.get("disposition"))
        && "CLOSED".equals(result.path("change_state").asString(""))
        && result.path("replace_committed").isBoolean()
        && completed == result.get("replace_committed").booleanValue()
        && completed == adopted(work)
        && appends.isArray()
        && appends.isEmpty()
        && deletions.isArray()
        && deletions.isEmpty();
  }

  private void end(Work work, boolean committed) {
    var payload =
        json.createObjectNode()
            .put("project_id", work.project().toString())
            .put("change_job_id", work.change().toString())
            .put("operation", "END_CHANGE")
            .put("disposition", committed ? "COMPLETED" : "ABANDONED");
    var end = finish.send(work.change(), work.project(), work.analysis(), payload);
    db.sql("UPDATE revision_preparation SET status='ENDING',end_job_id=? WHERE change_job_id=?")
        .params(end, work.change())
        .update();
  }

  // 실제 교체 결과가 있으면 이미 등록한 종료 명령을 유지한다.
  // 결과가 없으면 원본 REPLACE를 그대로 재전달한다. 이전 END의 본문을 재사용하지 않는다.
  private void reconcile(Work work, UUID rejectedEnd) {
    if (!rejectedEnd.equals(work.end())) return;
    if (adopted(work)) {
      end(work, true);
      return;
    }
    int pending =
        db.sql(
                """
                UPDATE outbox o SET next_attempt_at=clock_timestamp() FROM job j
                WHERE j.job_id=? AND j.job_id=o.job_id AND j.parent_job_id=? AND j.project_id=?
                  AND j.status='QUEUED' AND j.accepted_event_id IS NULL AND o.message_type='dataset.apply'
                  AND o.payload->'payload'->>'operation'='REPLACE'
                """)
            .params(work.apply(), work.change(), work.project())
            .update();
    if (pending != 1) throw new IllegalStateException("Missing original replacement");
    db.sql(
            "UPDATE revision_preparation SET status='REPLACING',end_job_id=NULL WHERE change_job_id=?")
        .param(work.change())
        .update();
  }

  private void close(Work work, boolean committed) {
    db.sql("UPDATE revision_preparation SET status='CLOSED' WHERE change_job_id=?")
        .param(work.change())
        .update();
    db.sql("UPDATE job SET status=?,completed_at=clock_timestamp() WHERE job_id=?")
        .params(committed ? "SUCCEEDED" : "FAILED", work.change())
        .update();
    db.sql("UPDATE project SET status='ACTIVE',current_job_id=NULL WHERE project_id=?")
        .param(work.project())
        .update();
    db.sql("UPDATE approved_change SET end_confirmed_at=clock_timestamp() WHERE change_job_id=?")
        .param(work.change())
        .update();
    rechecks.resume(work.project());
  }
}
