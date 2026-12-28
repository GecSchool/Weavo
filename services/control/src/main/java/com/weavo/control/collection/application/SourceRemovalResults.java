package com.weavo.control.collection.application;

import static com.weavo.control.analysis.application.InitialAnalysisResults.Outcome.*;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.worker.infrastructure.messaging.MessageValidation;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
class SourceRemovalResults {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final DatasetCommands commands;
  private final com.weavo.control.project.application.ArtifactRetirements artifacts;

  SourceRemovalResults(
      JdbcClient db,
      ObjectMapper json,
      DatasetCommands commands,
      com.weavo.control.project.application.ArtifactRetirements artifacts) {
    this.db = db;
    this.json = json;
    this.commands = commands;
    this.artifacts = artifacts;
  }

  boolean enqueue(UUID project, UUID analysis, UUID change) {
    var begin =
        db.sql(
                """
                SELECT o.payload->'payload' FROM job j JOIN outbox o USING(job_id)
                WHERE j.parent_job_id=? AND j.status='SUCCEEDED' AND o.payload->'payload'->>'operation'='BEGIN_CHANGE'
                """)
            .param(change)
            .query(String.class)
            .optional()
            .map(json::readTree)
            .orElse(null);
    if (begin == null || begin.path("delete_project_source_ids").isEmpty()) return false;
    if (commands.exists(change, "UPDATE_SOURCES")) return true;
    var deleted = ids(begin.get("delete_project_source_ids"));
    var remaining =
        db.sql(
                "SELECT project_source_id FROM project_source WHERE project_id=? AND status='ACTIVE' ORDER BY project_source_id")
            .param(project)
            .query(UUID.class)
            .list();
    var keep = new LinkedHashSet<UUID>(remaining);
    keep.removeAll(deleted);
    keep.addAll(ids(begin.get("add_project_source_ids")));
    if (begin.path("expected_schema_version").isNull()) {
      keep.addAll(
          db.sql(
                  "SELECT project_source_id FROM project_source WHERE project_id=? AND status IN ('NEEDS_REVIEW','APPLYING')")
              .param(project)
              .query(UUID.class)
              .list());
      keep.removeAll(deleted);
    }
    var payload =
        json.createObjectNode()
            .put("project_id", project.toString())
            .put("change_job_id", change.toString())
            .put("operation", "UPDATE_SOURCES");
    payload.set("expected_schema_version", begin.get("expected_schema_version"));
    payload.set("target_schema_version", begin.get("target_schema_version"));
    payload.putArray("prepared_results");
    var finalIds = payload.putArray("final_project_source_ids");
    keep.forEach(id -> finalIds.add(id.toString()));
    payload.set("delete_project_source_ids", begin.get("delete_project_source_ids"));
    commands.enqueue(project, analysis, change, payload);
    return true;
  }

  private record Write(
      UUID project,
      UUID analysis,
      UUID change,
      boolean current,
      boolean accepted,
      JsonNode command) {}

  Outcome receive(JsonNode event) {
    var result = event.path("payload");
    if (!event.path("event_type").asText("").equals("dataset.applied")) return UNHANDLED;
    if (result.hasNonNull("operation")
        && !result.path("operation").asText("").equals("UPDATE_SOURCES")) return UNHANDLED;
    var job = UUID.fromString(event.path("job_id").asText(""));
    var write =
        db.sql(
                """
                SELECT j.project_id,j.analysis_id,j.parent_job_id,p.current_job_id=j.parent_job_id AND p.status='APPLYING'
                  AND j.status='QUEUED',j.accepted_event_id IS NOT NULL,o.payload->'payload'
                FROM job j JOIN outbox o USING(job_id) JOIN project p USING(project_id)
                WHERE j.job_id=? AND o.message_type='dataset.apply'
                  AND o.payload->'payload'->>'operation'='UPDATE_SOURCES'
                FOR UPDATE OF p,j
                """)
            .param(job)
            .query((r, n) ->
                new Write(
                    r.getObject(1, UUID.class),
                    r.getObject(2, UUID.class),
                    r.getObject(3, UUID.class),
                    r.getBoolean(4),
                    r.getBoolean(5),
                    json.readTree(r.getString(6))))
            .optional()
            .orElse(null);
    if (write == null) return UNHANDLED;
    MessageValidation.eventType(event);
    if (write.accepted()) return DUPLICATE;
    var request = write.command();
    if (!write.current()
        || !request.get("project_id").equals(result.get("project_id"))
        || !request.get("change_job_id").equals(result.get("change_job_id"))) return STALE;
    boolean success = result.path("status").asText("").equals("SUCCEEDED");
    if (success) {
      boolean unpublished = request.get("expected_schema_version").isNull();
      var revision = result.path("dataset_revision");
      var resultLinks = ids(result.get("active_project_source_ids"));
      boolean matches =
          unpublished
              ? result.path("schema_version").isNull() && revision.isNull() && resultLinks.isEmpty()
              : request.get("target_schema_version").equals(result.get("schema_version"))
                  && revision.isIntegralNumber()
                  && revision.canConvertToLong()
                  && revision.longValue() > 0
                  && ids(request.get("final_project_source_ids")).equals(resultLinks);
      if (!matches || !result.path("error").isNull()) return STALE;
    } else if (result.path("status").asText("").equals("FAILED")) {
      MessageValidation.messageError(result.path("error"), "$.payload.error", false);
    } else return STALE;
    var eventId = UUID.fromString(event.get("event_id").stringValue());
    if (db.sql("INSERT INTO received_event(event_id,job_id) VALUES(?,?) ON CONFLICT DO NOTHING")
            .params(eventId, job)
            .update()
        == 0) return DUPLICATE;
    db.sql(
            """
            UPDATE job SET status=?,accepted_event_id=?,ingestion_result=CAST(? AS jsonb),completed_at=clock_timestamp()
            WHERE job_id=?
            """)
        .params(success ? "SUCCEEDED" : "FAILED", eventId, result.toString(), job)
        .update();
    if (success)
      for (var id : ids(request.get("delete_project_source_ids"))) {
        db.sql(
                "UPDATE project_source SET status='DELETED' WHERE project_source_id=? AND project_id=?")
            .params(id, write.project())
            .update();
        db.sql(
                "UPDATE source_issue SET resolved_at=clock_timestamp() WHERE project_source_id=? AND project_id=? AND resolved_at IS NULL")
            .params(id, write.project())
            .update();
      }
    if (success) artifacts.sources(List.copyOf(ids(request.get("delete_project_source_ids"))), job);
    commands.end(write.project(), write.analysis(), write.change(), success);
    return ACCEPTED;
  }

  Map<UUID, UUID> committed(UUID change) {
    return db.sql(
            """
            SELECT j.job_id,o.payload->'payload'->'delete_project_source_ids' FROM job j JOIN outbox o USING(job_id)
            WHERE j.parent_job_id=? AND j.status='SUCCEEDED' AND j.accepted_event_id IS NOT NULL
              AND o.payload->'payload'->>'operation'='UPDATE_SOURCES'
            """)
        .param(change)
        .query((r, n) -> {
          var result = new LinkedHashMap<UUID, UUID>();
          for (var link : ids(json.readTree(r.getString(2))))
            result.put(link, r.getObject(1, UUID.class));
          return result;
        })
        .optional()
        .orElseGet(LinkedHashMap::new);
  }

  private static Set<UUID> ids(JsonNode list) {
    if (list == null || !list.isArray()) throw new IllegalArgumentException("Invalid source list");
    var ids = new LinkedHashSet<UUID>();
    for (var id : list)
      if (!ids.add(UUID.fromString(id.stringValue())))
        throw new IllegalArgumentException("Duplicate source");
    return ids;
  }
}
