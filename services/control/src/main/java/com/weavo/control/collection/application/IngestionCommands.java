package com.weavo.control.collection.application;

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

@Service
public class IngestionCommands {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final int window;

  public IngestionCommands(
      JdbcClient db,
      ObjectMapper json,
      @Value("${weavo.ingestion.start-window-seconds:600}") int window) {
    if (window < 1) throw new IllegalArgumentException("Ingestion start window must be positive");
    this.db = db;
    this.json = json;
    this.window = window;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  UUID append(
      UUID collection, UUID source, UUID change, String mode, JsonNode target, JsonNode snapshot) {
    var project = UUID.fromString(target.get("project_id").stringValue());
    var link = UUID.fromString(target.get("project_source_id").stringValue());
    // Use the definition that produced this snapshot, even if a newer connector exists now.
    var payload =
        json.createObjectNode()
            .put("project_id", project.toString())
            .put("project_source_id", link.toString())
            .put("source_id", source.toString())
            .put("mode", mode)
            .put("change_job_id", change == null ? null : change.toString());
    payload.set("schema_version", target.get("schema_version"));
    payload.set("connector_revision", target.get("connector_revision"));
    payload.set("snapshot_ref", snapshot);
    payload.set("schema", target.get("schema"));
    payload.set("field_connectors", target.get("field_connectors"));

    var job = UUID.randomUUID();
    var now = db.sql("SELECT clock_timestamp()").query(Timestamp.class).single().toInstant();
    var command =
        new CommandEnvelope<>(
            1,
            "ingestion.execute",
            job.toString(),
            collection.toString(),
            now.toString(),
            now.plusSeconds(window).toString(),
            payload);
    db.sql(
            """
            INSERT INTO job(job_id,parent_job_id,project_id,source_id,job_type,status)
            VALUES(?,?,?,?,'INGESTION','QUEUED')
            """)
        .params(job, collection, project, source)
        .update();
    db.sql("INSERT INTO job_project_result(job_id,project_source_id,status) VALUES(?,?,'QUEUED')")
        .params(job, link)
        .update();
    db.sql(
            """
            INSERT INTO outbox(event_id,job_id,message_type,payload,worker_queue)
            VALUES(?,?,'ingestion.execute',CAST(? AS jsonb),'ingestion')
            """)
        .params(UUID.randomUUID(), job, json.writeValueAsString(command))
        .update();
    return job;
  }
}
