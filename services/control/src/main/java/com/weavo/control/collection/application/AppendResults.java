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

/** 적재 응답은 수집 시도와 별개로 적재 자식 작업당 한 번만 채택한다. */
@Service
public class AppendResults {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final CollectionSummary summary;

  public AppendResults(JdbcClient db, ObjectMapper json, CollectionSummary summary) {
    this.db = db;
    this.json = json;
    this.summary = summary;
  }

  private record Work(
      UUID collection,
      UUID project,
      UUID source,
      UUID link,
      UUID parent,
      String reason,
      JsonNode request,
      boolean accepted,
      boolean pending) {}

  @Transactional
  public Outcome receive(JsonNode event) {
    var result = event.path("payload");
    if (!"ingestion.completed".equals(event.path("event_type").asString(""))
        || !"APPEND".equals(result.path("mode").asString(""))) return Outcome.UNHANDLED;
    MessageValidation.eventType(event);
    var job = UUID.fromString(event.get("job_id").stringValue());
    var eventId = UUID.fromString(event.get("event_id").stringValue());
    var work = lock(job);
    if (work == null) return Outcome.STALE;
    if (work.accepted()) return Outcome.DUPLICATE;
    if (!work.pending() || !matches(work, result) || !validResult(result) || !current(work))
      return Outcome.STALE;

    if (db.sql("INSERT INTO received_event(event_id,job_id) VALUES (?,?) ON CONFLICT DO NOTHING")
            .params(eventId, job)
            .update()
        == 0) return Outcome.DUPLICATE;
    String status = result.get("status").stringValue();
    var count = result.get("normal_extracted_record_count");
    var error = result.get("error");
    db.sql(
            """
            UPDATE job SET status=?,completed_at=clock_timestamp(),accepted_event_id=?,
              ingestion_result=CAST(? AS jsonb) WHERE job_id=?
            """)
        .params(status, eventId, json.writeValueAsString(result), job)
        .update();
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
            work.link())
        .update();
    if ("SUCCEEDED".equals(status) && count.intValue() > 0)
      db.sql(
              "UPDATE project_source SET last_success_at=clock_timestamp() WHERE project_source_id=?")
          .param(work.link())
          .update();
    summary.afterResult(work.collection());
    return Outcome.ACCEPTED;
  }

  private static boolean validResult(JsonNode result) {
    var count = result.path("normal_extracted_record_count");
    if (!count.isNull()
        && (!count.isIntegralNumber() || !count.canConvertToInt() || count.intValue() < 0))
      return false;
    var revision = result.path("dataset_revision");
    if ("SUCCEEDED".equals(result.path("status").asString("")))
      return !count.isNull()
          && revision.isIntegralNumber()
          && revision.canConvertToLong()
          && revision.longValue() > 0
          && result.path("error").isNull();
    if (!"FAILED".equals(result.path("status").asString("")) || !revision.isNull()) return false;
    MessageValidation.messageError(result.get("error"), "$.payload.error", false);
    return true;
  }

  private static boolean matches(Work work, JsonNode result) {
    for (String key :
        List.of(
            "project_id",
            "project_source_id",
            "source_id",
            "mode",
            "schema_version",
            "connector_revision",
            "change_job_id"))
      if (!work.request().has(key) || !work.request().get(key).equals(result.get(key)))
        return false;
    return work.project().toString().equals(result.path("project_id").asString(""))
        && work.link().toString().equals(result.path("project_source_id").asString(""))
        && work.source().toString().equals(result.path("source_id").asString(""));
  }

  private boolean current(Work work) {
    var change = work.request().path("change_job_id");
    boolean initial = "INITIAL".equals(work.reason());
    if (initial) {
      if (work.parent() == null
          || !work.parent().toString().equals(change.asString(""))
          || work.request().path("schema_version").asInt(-1) != 1) return false;
      if (db.sql(
              """
              SELECT a.change_job_id FROM approved_change a
              JOIN project p ON p.project_id=a.project_id AND p.current_job_id=a.change_job_id
              JOIN job j ON j.job_id=a.change_job_id AND j.project_id=a.project_id
              WHERE a.change_job_id=? AND a.project_id=? AND a.end_confirmed_at IS NULL
                AND p.current_analysis_id=a.analysis_id AND p.status='APPLYING'
                AND j.job_type='CHANGE' AND j.status='RUNNING' AND j.analysis_id=a.analysis_id
              FOR UPDATE OF p,a,j
              """)
          .params(work.parent(), work.project())
          .query(UUID.class)
          .optional()
          .isEmpty()) return false;
    } else if (!change.isNull()
        || !("SCHEDULED".equals(work.reason()) || "MANUAL".equals(work.reason()))) return false;
    return db.sql(
            """
            SELECT project_source_id FROM project_source
            WHERE project_source_id=? AND project_id=? AND source_id=? AND connector_revision=?
              AND status=? FOR UPDATE
            """)
        .params(
            work.link(),
            work.project(),
            work.source(),
            work.request().get("connector_revision").intValue(),
            initial ? "APPLYING" : "ACTIVE")
        .query(UUID.class)
        .optional()
        .isPresent();
  }

  private Work lock(UUID job) {
    return db.sql(
            """
            SELECT c.job_id,j.project_id,j.source_id,r.project_source_id,c.parent_job_id,
              original.payload->'payload'->>'execution_reason',(request.payload->'payload')::text,
              j.accepted_event_id IS NOT NULL,
              j.status IN ('QUEUED','RUNNING') AND r.status IN ('QUEUED','RUNNING')
                AND c.accepted_event_id IS NOT NULL AND cr.can_ingest
            FROM job j JOIN job c ON c.job_id=j.parent_job_id AND c.source_id=j.source_id
            JOIN job_project_result r ON r.job_id=j.job_id
            JOIN job_project_result cr ON cr.job_id=c.job_id AND cr.project_source_id=r.project_source_id
              AND cr.ingestion_job_id=j.job_id
            JOIN outbox request ON request.job_id=j.job_id AND request.worker_queue='ingestion'
            JOIN outbox original ON original.job_id=c.job_id AND original.worker_queue IN ('priority','scheduled')
            WHERE j.job_id=? AND j.job_type='INGESTION' AND c.job_type='COLLECTION'
              AND request.message_type='ingestion.execute' AND original.message_type='collection.execute'
              AND request.payload->>'job_id'=j.job_id::text AND request.payload->>'parent_job_id'=c.job_id::text
              AND original.payload->'payload'->>'source_id'=c.source_id::text
              AND EXISTS (SELECT 1 FROM jsonb_array_elements(original.payload->'payload'->'projects') t
                  WHERE t->>'project_source_id'=r.project_source_id::text AND t->>'project_id'=j.project_id::text
                    AND t->'schema_version'=request.payload->'payload'->'schema_version'
                    AND t->'connector_revision'=request.payload->'payload'->'connector_revision')
            FOR UPDATE OF c,j,r,cr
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
                json.readTree(r.getString(7)),
                r.getBoolean(8),
                r.getBoolean(9)))
        .optional()
        .orElse(null);
  }
}
