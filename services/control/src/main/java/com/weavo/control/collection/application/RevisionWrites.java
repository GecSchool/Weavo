package com.weavo.control.collection.application;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.worker.infrastructure.messaging.MessageValidation;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** PREPARE 결과를 변경 작업에 귀속한다. 준비 성공 시에도 기존 공개 연결은 유지한다. */
@Service
public class RevisionWrites {
  private final FieldFailureEvidence evidence;
  private final JdbcClient db;
  private final ObjectMapper json;
  private final RevisionFinish finish;

  public RevisionWrites(
      FieldFailureEvidence evidence, JdbcClient db, ObjectMapper json, RevisionFinish finish) {
    this.evidence = evidence;
    this.db = db;
    this.json = json;
    this.finish = finish;
  }

  private record Write(
      UUID change,
      UUID collection,
      UUID link,
      JsonNode request,
      JsonNode original,
      boolean accepted,
      boolean pending) {}

  @Transactional
  public Outcome receive(JsonNode event) {
    var result = event.path("payload");
    if (!"ingestion.completed".equals(event.path("event_type").asString(""))
        || !"PREPARE".equals(result.path("mode").asString(""))) return Outcome.UNHANDLED;
    MessageValidation.eventType(event);
    var job = UUID.fromString(event.get("job_id").stringValue());
    var eventId = UUID.fromString(event.get("event_id").stringValue());
    var write = lock(job);
    if (write == null) return Outcome.STALE;
    if (write.accepted()) return Outcome.DUPLICATE;
    if (!write.pending()
        || !matches(write, result)
        || !finish.current(write.change(), write.collection(), write.original())
        || !active(write)) return Outcome.STALE;

    if (db.sql("INSERT INTO received_event(event_id,job_id) VALUES(?,?) ON CONFLICT DO NOTHING")
            .params(eventId, job)
            .update()
        == 0) return Outcome.DUPLICATE;
    db.sql(
            """
            UPDATE job SET status=?,completed_at=clock_timestamp(),accepted_event_id=?,
              ingestion_result=CAST(? AS jsonb) WHERE job_id=?
            """)
        .params(result.get("status").stringValue(), eventId, json.writeValueAsString(result), job)
        .update();
    var count = result.get("normal_extracted_record_count");
    var error = result.get("error");
    evidence.register(job, write.link(), error);
    db.sql(
            """
            UPDATE job_project_result r SET status=j.status,completed_at=j.completed_at,
              normal_extracted_record_count=?,error=CAST(? AS jsonb)
            FROM job j WHERE j.job_id=? AND r.job_id=j.job_id AND r.project_source_id=?
            """)
        .params(
            count.isNull() ? null : count.intValue(),
            error.isNull() ? null : error.toString(),
            job,
            write.link())
        .update();
    finish.afterResult(write.change());
    return Outcome.ACCEPTED;
  }

  private static boolean matches(Write write, JsonNode result) {
    for (var key :
        List.of(
            "project_id",
            "project_source_id",
            "source_id",
            "mode",
            "schema_version",
            "connector_revision",
            "change_job_id")) {
      if (!write.request().has(key) || !write.request().get(key).equals(result.get(key)))
        return false;
    }
    var count = result.path("normal_extracted_record_count");
    if (!result.path("dataset_revision").isNull()
        || (!count.isNull()
            && (!count.isIntegralNumber() || !count.canConvertToInt() || count.intValue() < 0)))
      return false;
    var status = result.path("status").asString("");
    if ("SUCCEEDED".equals(status)) return !count.isNull() && result.path("error").isNull();
    if (!"FAILED".equals(status)) return false;
    MessageValidation.messageError(result.path("error"), "$.payload.error", false);
    return true;
  }

  // 수집 작업을 먼저 잠근 뒤 다른 출처와 공유하는 변경 작업을 잠근다.
  private Write lock(UUID job) {
    return db.sql(
            """
            SELECT c.parent_job_id,c.job_id,r.project_source_id,req.payload->'payload',orig.payload->'payload',
                   j.accepted_event_id IS NOT NULL,
                   j.status IN ('QUEUED','RUNNING') AND r.status IN ('QUEUED','RUNNING')
                     AND c.accepted_event_id IS NOT NULL AND cr.can_ingest
            FROM job j JOIN job c ON c.job_id=j.parent_job_id AND c.project_id=j.project_id AND c.source_id=j.source_id
            JOIN job_project_result r ON r.job_id=j.job_id
            JOIN job_project_result cr ON cr.job_id=c.job_id AND cr.project_source_id=r.project_source_id
              AND cr.ingestion_job_id=j.job_id
            JOIN job_execution_link l ON l.collection_job_id=c.job_id AND l.request_job_id=c.parent_job_id
              AND l.project_source_id=r.project_source_id
            JOIN outbox req ON req.job_id=j.job_id AND req.message_type='ingestion.execute' AND req.worker_queue='ingestion'
            JOIN outbox orig ON orig.job_id=c.job_id AND orig.message_type='collection.execute' AND orig.worker_queue='priority'
            WHERE j.job_id=? AND j.job_type='INGESTION' AND c.job_type='COLLECTION'
              AND req.payload->>'job_id'=j.job_id::text AND req.payload->>'parent_job_id'=c.job_id::text
              AND req.payload->'payload'->>'project_id'=j.project_id::text
              AND req.payload->'payload'->>'source_id'=j.source_id::text
              AND req.payload->'payload'->>'project_source_id'=r.project_source_id::text
              AND req.payload->'payload'->>'change_job_id'=c.parent_job_id::text
              AND orig.payload->>'job_id'=c.job_id::text AND orig.payload->>'parent_job_id'=c.parent_job_id::text
              AND orig.payload->'payload'->>'source_id'=c.source_id::text
              AND orig.payload->'payload'->>'execution_reason'='REVISION'
              AND EXISTS (SELECT 1 FROM jsonb_array_elements(orig.payload->'payload'->'projects') t
                    WHERE t->>'project_source_id'=r.project_source_id::text AND t->>'project_id'=j.project_id::text
                      AND t->>'collection_mode'='FULL'
                      AND t->'schema_version'=req.payload->'payload'->'schema_version'
                      AND t->'connector_revision'=req.payload->'payload'->'connector_revision'
                      AND t->'field_connectors'=req.payload->'payload'->'field_connectors'
                      AND t->'schema'=req.payload->'payload'->'schema')
            FOR UPDATE OF c,j,r,cr
            """)
        .param(job)
        .query((r, n) ->
            new Write(
                r.getObject(1, UUID.class),
                r.getObject(2, UUID.class),
                r.getObject(3, UUID.class),
                json.readTree(r.getString(4)),
                json.readTree(r.getString(5)),
                r.getBoolean(6),
                r.getBoolean(7)))
        .optional()
        .orElse(null);
  }

  // 공개 연결에 기록된 revision은 기존 데이터의 값이다. 후보 revision은 승인 변경에서 확인한다.
  private boolean active(Write write) {
    return db.sql(
            """
            SELECT project_source_id FROM project_source
            WHERE project_source_id=? AND project_id=? AND source_id=? AND status='ACTIVE'
            FOR SHARE
            """)
        .params(
            write.link(),
            UUID.fromString(write.request().get("project_id").stringValue()),
            UUID.fromString(write.request().get("source_id").stringValue()))
        .query(UUID.class)
        .optional()
        .isPresent();
  }
}
