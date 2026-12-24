package com.weavo.control.collection.application;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import com.weavo.worker.infrastructure.messaging.MessageValidation;
import java.sql.Timestamp;
import java.util.HashSet;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 승인된 변경의 OPEN과 비공개 스키마 준비를 순서대로 확인한다. */
@Service
public class RevisionStart {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final RevisionCollections collections;
  private final RevisionFinish finish;
  private final int window;

  public RevisionStart(
      JdbcClient db,
      ObjectMapper json,
      RevisionCollections collections,
      RevisionFinish finish,
      @Value("${weavo.approval.start-window-seconds:600}") int window) {
    if (window < 1) throw new IllegalArgumentException("Approval start window must be positive");
    this.db = db;
    this.json = json;
    this.collections = collections;
    this.finish = finish;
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
      boolean accepted) {}

  @Transactional
  public Outcome receive(JsonNode event) {
    var result = event.path("payload");
    var type = event.path("event_type").asString("");
    boolean begin =
        "dataset.applied".equals(type)
            && "BEGIN_CHANGE".equals(result.path("operation").asString(""));
    if (!begin && !"schema.prepared".equals(type)) return Outcome.UNHANDLED;
    MessageValidation.eventType(event);
    var job = UUID.fromString(event.get("job_id").stringValue());
    var eventId = UUID.fromString(event.get("event_id").stringValue());
    var change = lock(job, begin);
    if (change == null) return Outcome.UNHANDLED;
    if (change.accepted()) return Outcome.DUPLICATE;
    if (!change.current() || !matches(change, result, begin)) return Outcome.STALE;
    boolean success = "SUCCEEDED".equals(result.path("status").asString(""));
    if (success) {
      if (!result.path("error").isNull() || (begin && !open(result))) return Outcome.STALE;
    } else if ("FAILED".equals(result.path("status").asString(""))) {
      MessageValidation.messageError(result.path("error"), "$.payload.error", false);
      if ((result.path("error").hasNonNull("retryable")
              && result.get("error").get("retryable").booleanValue())
          || (begin && result.hasNonNull("change_state"))) return Outcome.STALE;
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
        .params(result.get("status").stringValue(), eventId, result.toString(), job)
        .update();
    if (success && begin) {
      prepare(change);
    } else if (success) {
      collections.enqueue(
          change.project(),
          change.analysis(),
          change.parent(),
          change.candidate(),
          change.begin(),
          change.request().get("schema"));
    } else if (!begin) {
      // OPEN을 확인한 변경만 종료를 요청한다. BEGIN 거절에는 수집·종료를 발행하지 않는다.
      finish.abandon(change.parent());
    }
    return Outcome.ACCEPTED;
  }

  private Change lock(UUID job, boolean begin) {
    return db.sql(
            """
            SELECT c.project_id,c.analysis_id,c.change_job_id,c.candidate_settings,
                   original.payload->'payload',request.payload->'payload',
                   p.status='APPLYING' AND p.current_job_id=c.change_job_id
                     AND p.current_analysis_id=c.analysis_id AND c.end_confirmed_at IS NULL
                     AND a.current_revision=c.candidate_revision
                     AND parent.status='RUNNING' AND child.status='QUEUED'
                     AND (child.job_id=b.job_id OR
                          (b.status='SUCCEEDED' AND b.accepted_event_id IS NOT NULL
                           AND b.ingestion_result->>'change_state'='OPEN'
                           AND b.ingestion_result->>'operation'='BEGIN_CHANGE'
                           AND b.ingestion_result->>'change_job_id'=c.change_job_id::text
                           AND b.ingestion_result->>'project_id'=c.project_id::text)),
                   child.accepted_event_id IS NOT NULL
            FROM job child JOIN job parent ON parent.job_id=child.parent_job_id
            JOIN approved_change c ON c.change_job_id=parent.job_id
            JOIN analysis a ON a.analysis_id=c.analysis_id AND a.project_id=c.project_id
            JOIN project p ON p.project_id=c.project_id
            JOIN outbox request ON request.job_id=child.job_id AND request.worker_queue='ingestion'
            JOIN job b ON b.parent_job_id=parent.job_id AND b.job_type='DATASET_APPLY'
            JOIN outbox original ON original.job_id=b.job_id AND original.worker_queue='ingestion'
            WHERE child.job_id=? AND child.job_type=? AND request.message_type=?
              AND a.mode='SCHEMA_REVISION' AND parent.job_type='CHANGE'
              AND parent.project_id=c.project_id AND parent.analysis_id=c.analysis_id
              AND child.project_id=c.project_id AND child.analysis_id=c.analysis_id
              AND b.project_id=c.project_id AND b.analysis_id=c.analysis_id
              AND (child.job_type='SCHEMA_PREPARE' OR b.job_id=child.job_id)
              AND request.payload->>'job_id'=child.job_id::text
              AND request.payload->>'parent_job_id'=parent.job_id::text
              AND original.message_type='dataset.apply'
              AND original.payload->>'job_id'=b.job_id::text
              AND original.payload->>'parent_job_id'=parent.job_id::text
              AND original.payload->'payload'->>'operation'='BEGIN_CHANGE'
              AND original.payload->'payload'->>'change_type'='SCHEMA_REVISION'
              AND original.payload->'payload'->>'project_id'=c.project_id::text
              AND original.payload->'payload'->>'change_job_id'=c.change_job_id::text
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
                r.getBoolean(8)))
        .optional()
        .orElse(null);
  }

  private static boolean matches(Change change, JsonNode result, boolean begin) {
    var request = change.request();
    var previous = change.begin().path("expected_schema_version");
    var target = change.begin().path("target_schema_version");
    if (!previous.isIntegralNumber()
        || !previous.canConvertToInt()
        || previous.intValue() < 1
        || !target.isIntegralNumber()
        || !target.canConvertToInt()
        || target.longValue() != previous.longValue() + 1
        || !empty(change.begin(), "add_project_source_ids")
        || !empty(change.begin(), "delete_project_source_ids")
        || !change.project().toString().equals(result.path("project_id").asString(""))
        || !change.parent().toString().equals(result.path("change_job_id").asString(""))
        || !request.path("project_id").equals(result.get("project_id"))
        || !request.path("change_job_id").equals(result.get("change_job_id"))) return false;
    if (begin) return request.equals(change.begin());
    return target.equals(request.get("schema_version"))
        && target.equals(result.get("schema_version"))
        && schema(change.candidate()).equals(request.get("schema"));
  }

  private static boolean empty(JsonNode object, String field) {
    return object.path(field).isArray() && object.get(field).isEmpty();
  }

  static boolean open(JsonNode result) {
    var revision = result.path("dataset_revision");
    return "OPEN".equals(result.path("change_state").asString(""))
        && result.path("disposition").isNull()
        && revision.isIntegralNumber()
        && revision.canConvertToLong()
        && revision.longValue() > 0
        && empty(result, "committed_appends")
        && empty(result, "committed_deletions")
        && result.path("replace_committed").isBoolean()
        && !result.get("replace_committed").booleanValue();
  }

  private static JsonNode schema(JsonNode candidate) {
    var schema = candidate.path("schema").deepCopy();
    MessageValidation.schema(schema, "$.payload.schema", false);
    var ids = new HashSet<String>();
    var orders = new HashSet<Integer>();
    for (var raw : schema.get("fields")) {
      var field = (ObjectNode) raw;
      field.remove("recommendation_reason");
      if (!field.has("description")) field.putNull("description");
      MessageValidation.nonnegative(field.path("display_order"), "$.display_order", false);
      if (!ids.add(field.get("field_id").stringValue())
          || !orders.add(field.get("display_order").intValue()))
        throw new IllegalStateException("Duplicate approved schema field or display order");
    }
    if (ids.isEmpty()) throw new IllegalStateException("Missing approved schema fields");
    return schema;
  }

  private void prepare(Change change) {
    var payload =
        json.createObjectNode()
            .put("project_id", change.project().toString())
            .put("change_job_id", change.parent().toString());
    payload.set("schema_version", change.begin().get("target_schema_version"));
    payload.set("schema", schema(change.candidate()));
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
