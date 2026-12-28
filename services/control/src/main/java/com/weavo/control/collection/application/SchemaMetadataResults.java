package com.weavo.control.collection.application;

import static com.weavo.control.analysis.application.InitialAnalysisResults.Outcome.*;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.worker.infrastructure.messaging.MessageValidation;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
class SchemaMetadataResults {
  private final JdbcClient db;
  private final ObjectMapper json;

  SchemaMetadataResults(JdbcClient db, ObjectMapper json) {
    this.db = db;
    this.json = json;
  }

  private record Write(
      UUID project, UUID analysis, boolean current, boolean accepted, JsonNode request) {}

  Outcome receive(JsonNode event) {
    var data = event.path("payload");
    if (!"dataset.applied".equals(event.path("event_type").asText(""))
        || !"UPDATE_SCHEMA_METADATA".equals(data.path("operation").asText(""))) return UNHANDLED;
    MessageValidation.eventType(event);
    var job = UUID.fromString(event.get("job_id").stringValue());
    var write =
        db.sql(
                """
                SELECT j.project_id,j.analysis_id,j.status='QUEUED' AND p.current_job_id=j.job_id AND p.status='APPLYING',
                       j.accepted_event_id IS NOT NULL,o.payload->'payload'
                FROM job j JOIN outbox o USING(job_id) JOIN project p USING(project_id)
                WHERE j.job_id=? AND j.job_type='DATASET_APPLY' AND o.message_type='dataset.apply'
                  AND o.payload->'payload'->>'operation'='UPDATE_SCHEMA_METADATA'
                FOR UPDATE OF p,j
                """)
            .param(job)
            .query((r, n) ->
                new Write(
                    r.getObject(1, UUID.class),
                    r.getObject(2, UUID.class),
                    r.getBoolean(3),
                    r.getBoolean(4),
                    json.readTree(r.getString(5))))
            .optional()
            .orElse(null);
    if (write == null
        || !write.request().get("project_id").equals(data.get("project_id"))
        || !data.path("change_job_id").isNull()) return STALE;
    if (write.accepted()) return DUPLICATE;
    if (!write.current()) return STALE;
    String status = data.path("status").asText("");
    boolean success = "SUCCEEDED".equals(status);
    if (success) {
      if (!data.path("error").isNull()
          || !write.request().get("expected_schema_version").equals(data.get("schema_version"))
          || !data.path("metadata_revision").isIntegralNumber()
          || !data.path("metadata_revision").canConvertToLong()
          || data.get("metadata_revision").longValue() - 1
              != write.request().get("expected_metadata_revision").longValue()) return STALE;
    } else if (status.equals("FAILED")) {
      MessageValidation.messageError(data.path("error"), "$.payload.error", false);
    } else return STALE;
    var id = UUID.fromString(event.get("event_id").stringValue());
    if (db.sql("INSERT INTO received_event(event_id,job_id) VALUES(?,?) ON CONFLICT DO NOTHING")
            .params(id, job)
            .update()
        == 0) return DUPLICATE;
    db.sql(
            "UPDATE job SET status=?,accepted_event_id=?,ingestion_result=CAST(? AS jsonb),completed_at=clock_timestamp() WHERE job_id=?")
        .params(status, id, data.toString(), job)
        .update();
    db.sql("UPDATE project SET status='ACTIVE',current_job_id=NULL WHERE project_id=?")
        .param(write.project())
        .update();
    return ACCEPTED;
  }
}
