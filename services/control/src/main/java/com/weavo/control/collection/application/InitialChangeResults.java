package com.weavo.control.collection.application;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import com.weavo.worker.infrastructure.messaging.MessageValidation;
import java.sql.Timestamp;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 공개 전 최초 변경은 스키마를 준비하고, 공개 v1 재확인은 승인된 연결만 바로 수집한다. */
@Service
public class InitialChangeResults {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final InitialCollections collections;
  private final SourceRemovalResults removals;
  private final RecheckRequests rechecks;
  private final int window;

  public InitialChangeResults(
      JdbcClient db,
      ObjectMapper json,
      InitialCollections collections,
      RecheckRequests rechecks,
      SourceRemovalResults removals,
      @Value("${weavo.approval.start-window-seconds:600}") int window) {
    this.db = db;
    this.json = json;
    this.collections = collections;
    this.rechecks = rechecks;
    this.removals = removals;
    this.window = window;
  }

  private record Change(
      UUID project,
      UUID analysis,
      UUID parent,
      JsonNode candidate,
      JsonNode begin,
      JsonNode request,
      boolean current,
      boolean accepted,
      boolean recheck) {
    boolean addition() {
      return "SOURCE_CHANGE".equals(begin.path("change_type").asString(""));
    }
  }

  public record Preparation(UUID project, JsonNode schema) {}

  /** 조회 전후에 같은 OPEN 변경과 발행 예약이 유효한지 짧은 트랜잭션으로 확인한다. */
  @Transactional
  public Optional<Preparation> pendingPreparation(UUID job, UUID event, int attempt, String body) {
    var change = lock(job, false);
    if (change == null || !change.current() || change.accepted()) return Optional.empty();
    var request = change.request();
    if (!change.project().toString().equals(request.path("project_id").asString(""))
        || !change.parent().toString().equals(request.path("change_job_id").asString(""))
        || !request.path("schema_version").isIntegralNumber()
        || !request.path("schema_version").canConvertToInt()
        || request.path("schema_version").intValue() != 1) return Optional.empty();
    boolean reserved =
        db.sql(
                """
                SELECT EXISTS(SELECT 1 FROM outbox
                  WHERE job_id=? AND event_id=? AND attempts=? AND payload=CAST(? AS jsonb)
                    AND payload->>'job_id'=job_id::text AND payload->>'parent_job_id'=?)
                """)
            .params(job, event, attempt, body, change.parent().toString())
            .query(Boolean.class)
            .single();
    return reserved
        ? Optional.of(new Preparation(change.project(), request.path("schema")))
        : Optional.empty();
  }

  @Transactional
  public Outcome receive(JsonNode event) {
    var payload = event.path("payload");
    boolean begin =
        "dataset.applied".equals(event.path("event_type").asString(""))
            && "BEGIN_CHANGE".equals(payload.path("operation").asString(""));
    if (!begin && !"schema.prepared".equals(event.path("event_type").asString("")))
      return Outcome.UNHANDLED;
    MessageValidation.eventType(event);
    var job = UUID.fromString(event.get("job_id").stringValue());
    var eventId = UUID.fromString(event.get("event_id").stringValue());
    var change = lock(job, begin);
    if (change == null) return Outcome.UNHANDLED;
    if (change.accepted()) return Outcome.DUPLICATE;
    if (!change.current() || !belongsTo(change, payload)) return Outcome.STALE;
    if (begin && change.recheck() && !RecheckChange.matches(db, change.parent(), job))
      return Outcome.STALE;

    String status = payload.path("status").asString("");
    boolean success = "SUCCEEDED".equals(status);
    if (success) {
      if (!payload.path("error").isNull()
          || (begin
              && !open(
                  payload,
                  change.addition() && !change.begin().path("expected_schema_version").isNull())))
        return Outcome.STALE;
    } else if ("FAILED".equals(status)) {
      MessageValidation.messageError(payload.path("error"), "$.payload.error", false);
      if (begin && (change.recheck() || change.addition()) && !rejected(payload))
        return Outcome.STALE;
    } else {
      return Outcome.STALE;
    }
    if (db.sql("INSERT INTO received_event(event_id,job_id) VALUES (?,?) ON CONFLICT DO NOTHING")
            .params(eventId, job)
            .update()
        == 0) return Outcome.DUPLICATE;
    db.sql(
            """
            UPDATE job SET status=?,completed_at=clock_timestamp(),accepted_event_id=?,
              ingestion_result=CAST(? AS jsonb) WHERE job_id=?
            """)
        .params(status, eventId, json.writeValueAsString(payload), job)
        .update();
    if (!success && begin && (change.recheck() || change.addition())) {
      reject(change);
      rechecks.resume(change.project());
    } else if (success && begin && !change.addition()) {
      prepare(change);
    } else if (success
        && begin
        && change.addition()
        && change.begin().path("add_project_source_ids").isEmpty()) {
      if (!removals.enqueue(change.project(), change.analysis(), change.parent()))
        throw new IllegalStateException("No approved source removal");
    } else if (success) {
      collections.enqueue(
          change.project(),
          change.analysis(),
          change.parent(),
          change.candidate(),
          change.addition() ? approvedSchema(change) : change.request().get("schema"),
          change.begin());
    }
    return Outcome.ACCEPTED;
  }

  private static boolean open(JsonNode p, boolean addition) {
    var revision = p.path("dataset_revision");
    return "OPEN".equals(p.path("change_state").asString(""))
        && p.path("disposition").isNull()
        && (addition
            ? revision.isIntegralNumber() && revision.canConvertToLong() && revision.longValue() > 0
            : revision.isNull())
        && p.path("committed_appends").isArray()
        && p.path("committed_appends").isEmpty()
        && p.path("committed_deletions").isArray()
        && p.path("committed_deletions").isEmpty()
        && p.path("replace_committed").isBoolean()
        && !p.path("replace_committed").booleanValue();
  }

  // Ingestion에서 변경 가드를 만들기 전에 확정한 업무 거절만 해제한다.
  private static boolean rejected(JsonNode result) {
    var error = result.path("error");
    return Set.of("REVISION_CONFLICT", "INVALID_CHANGE", "SOURCE_DELETED", "PROJECT_DELETED")
            .contains(error.path("code").asString(""))
        && (!error.hasNonNull("retryable") || !error.get("retryable").booleanValue())
        && !result.hasNonNull("change_state")
        && !result.hasNonNull("disposition")
        && !result.hasNonNull("dataset_revision")
        && (!result.hasNonNull("replace_committed")
            || (result.get("replace_committed").isBoolean()
                && !result.get("replace_committed").booleanValue()))
        && empty(result, "committed_appends")
        && empty(result, "committed_deletions");
  }

  private static boolean empty(JsonNode result, String key) {
    return !result.hasNonNull(key) || (result.get(key).isArray() && result.get(key).isEmpty());
  }

  private void reject(Change change) {
    var links =
        change.recheck()
            ? change.begin().get("target_project_source_ids")
            : change.begin().get("add_project_source_ids");
    for (var link : links) {
      db.sql(
              "UPDATE project_source SET status='NEEDS_REVIEW' WHERE project_id=? AND project_source_id=?")
          .params(change.project(), UUID.fromString(link.stringValue()))
          .update();
    }
    db.sql("UPDATE job SET status='FAILED',completed_at=clock_timestamp() WHERE job_id=?")
        .param(change.parent())
        .update();
    db.sql(
            "UPDATE project SET status=?,current_job_id=NULL WHERE project_id=? AND current_job_id=?")
        .params(
            change.addition() && !change.begin().path("expected_schema_version").isNull()
                ? "ACTIVE"
                : "NEEDS_REVIEW",
            change.project(),
            change.parent())
        .update();
    db.sql("UPDATE approved_change SET end_confirmed_at=clock_timestamp() WHERE change_job_id=?")
        .param(change.parent())
        .update();
  }

  private static boolean belongsTo(Change c, JsonNode result) {
    String project = c.project().toString();
    String parent = c.parent().toString();
    if (!project.equals(result.path("project_id").asString(""))
        || !parent.equals(result.path("change_job_id").asString(""))
        || !project.equals(c.request().path("project_id").asString(""))
        || !parent.equals(c.request().path("change_job_id").asString(""))) return false;
    if ("BEGIN_CHANGE".equals(c.request().path("operation").asString("")))
      return "BEGIN_CHANGE".equals(result.path("operation").asString(""));
    var version = result.path("schema_version");
    return version.isIntegralNumber()
        && version.canConvertToInt()
        && version.intValue() == 1
        && c.request().path("schema_version").equals(version);
  }

  // 결과에 없는 변경 유형과 목표 버전은 최초 승인 명령에서 가져온다.
  private Change lock(UUID job, boolean begin) {
    return db.sql(
            """
            SELECT c.project_id,c.analysis_id,c.change_job_id,c.candidate_settings::text,
                   (original.payload->'payload')::text,(request.payload->'payload')::text,
                   p.status='APPLYING' AND p.current_job_id=c.change_job_id
                     AND p.current_analysis_id=c.analysis_id AND c.end_confirmed_at IS NULL
                     AND parent.status='RUNNING' AND child.status='QUEUED'
                     AND (child.job_id=b.job_id OR
                          (b.status='SUCCEEDED' AND b.accepted_event_id IS NOT NULL
                           AND b.ingestion_result->>'change_state'='OPEN')) AS current_change,
                   child.accepted_event_id IS NOT NULL AS accepted, x.mode='RECHECK_SOURCE'
            FROM job child JOIN job parent ON parent.job_id=child.parent_job_id
            JOIN approved_change c ON c.change_job_id=parent.job_id
            JOIN analysis x ON x.analysis_id=c.analysis_id AND x.project_id=c.project_id
            JOIN project p ON p.project_id=c.project_id
            JOIN outbox request ON request.job_id=child.job_id AND request.worker_queue='ingestion'
            JOIN job b ON b.parent_job_id=parent.job_id AND b.job_type='DATASET_APPLY'
            JOIN outbox original ON original.job_id=b.job_id AND original.worker_queue='ingestion'
            WHERE child.job_id=? AND child.job_type=? AND request.message_type=?
              AND parent.job_type='CHANGE' AND parent.project_id=c.project_id
              AND parent.analysis_id=c.analysis_id AND child.project_id=c.project_id
              AND child.analysis_id=c.analysis_id AND b.project_id=c.project_id
              AND b.analysis_id=c.analysis_id
              AND (child.job_type='SCHEMA_PREPARE' OR b.job_id=child.job_id)
              AND original.message_type='dataset.apply'
              AND original.payload->'payload'->>'operation'='BEGIN_CHANGE'
              AND original.payload->'payload'->>'project_id'=c.project_id::text
              AND original.payload->'payload'->>'change_job_id'=c.change_job_id::text
              AND ((original.payload->'payload'->>'change_type'='INITIAL'
                    AND original.payload->'payload'->'expected_schema_version'='null'::jsonb)
                OR (x.mode='SOURCE_ATTACHMENT' AND child.job_id=b.job_id
                    AND original.payload->'payload'->>'change_type'='SOURCE_CHANGE'
                    AND (original.payload->'payload'->'expected_schema_version'='null'::jsonb
                      OR original.payload->'payload'->'expected_schema_version'=original.payload->'payload'->'target_schema_version'))
                OR (x.mode='RECHECK_SOURCE' AND child.job_id=b.job_id
                    AND original.payload->'payload'->>'change_type'='SOURCE_CHANGE'
                    AND original.payload->'payload'->'expected_schema_version'='1'::jsonb))
              AND (x.mode='SOURCE_ATTACHMENT' OR original.payload->'payload'->'target_schema_version'='1'::jsonb)
            FOR UPDATE OF p,c,parent,child
            """)
        .params(
            job,
            begin ? "DATASET_APPLY" : "SCHEMA_PREPARE",
            begin ? "dataset.apply" : "schema.prepare")
        .query((r, n) ->
            new Change(
                r.getObject(1, UUID.class),
                r.getObject(2, UUID.class),
                r.getObject(3, UUID.class),
                json.readTree(r.getString(4)),
                json.readTree(r.getString(5)),
                json.readTree(r.getString(6)),
                r.getBoolean(7),
                r.getBoolean(8),
                r.getBoolean(9)))
        .optional()
        .orElse(null);
  }

  private static JsonNode approvedSchema(Change change) {
    var schema = change.candidate().path("schema").deepCopy();
    MessageValidation.schema(schema, "$.payload.schema", false);
    for (var raw : schema.get("fields")) {
      var field = (ObjectNode) raw;
      field.remove("recommendation_reason");
      // 설명 초기화 이전에 승인된 스냅샷도 기존 표시 순서와 입력값을 유지한다.
      if (!field.has("description")) field.putNull("description");
      MessageValidation.nonnegative(field.path("display_order"), "$.display_order", false);
    }
    return schema;
  }

  private void prepare(Change change) {
    var schema = approvedSchema(change);
    var payload =
        json.createObjectNode()
            .put("project_id", change.project().toString())
            .put("change_job_id", change.parent().toString())
            .put("schema_version", 1);
    payload.set("schema", schema);
    var job = UUID.randomUUID();
    var now = db.sql("SELECT clock_timestamp()").query(Timestamp.class).single().toInstant();
    var command =
        new CommandEnvelope<>(
            1,
            "schema.prepare",
            job.toString(),
            change.parent().toString(),
            now.toString(),
            now.plusSeconds(window).toString(),
            payload);
    db.sql(
            """
            INSERT INTO job(job_id,parent_job_id,project_id,analysis_id,job_type,status)
            VALUES(?,?,?,?,'SCHEMA_PREPARE','QUEUED')
            """)
        .params(job, change.parent(), change.project(), change.analysis())
        .update();
    db.sql(
            """
            INSERT INTO outbox(event_id,job_id,message_type,payload,worker_queue)
            VALUES(?,?,'schema.prepare',CAST(? AS jsonb),'ingestion')
            """)
        .params(UUID.randomUUID(), job, json.writeValueAsString(command))
        .update();
  }
}
