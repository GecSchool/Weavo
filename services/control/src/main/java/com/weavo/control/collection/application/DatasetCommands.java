package com.weavo.control.collection.application;

import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import java.sql.Timestamp;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
public class DatasetCommands {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final int window;

  public DatasetCommands(
      JdbcClient db,
      ObjectMapper json,
      @Value("${weavo.approval.start-window-seconds:600}") int window) {
    this.db = db;
    this.json = json;
    this.window = window;
  }

  public void end(UUID project, UUID analysis, UUID change, boolean success) {
    if (exists(change, "END_CHANGE")) return;
    enqueue(
        project,
        analysis,
        change,
        json.createObjectNode()
            .put("project_id", project.toString())
            .put("change_job_id", change.toString())
            .put("operation", "END_CHANGE")
            .put("disposition", success ? "COMPLETED" : "ABANDONED"));
  }

  boolean exists(UUID parent, String operation) {
    return db.sql(
            """
            SELECT EXISTS(SELECT 1 FROM job j JOIN outbox o USING(job_id)
             WHERE j.parent_job_id=? AND o.message_type='dataset.apply' AND o.payload->'payload'->>'operation'=?)
            """)
        .params(parent, operation)
        .query(Boolean.class)
        .single();
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public UUID enqueue(UUID project, UUID analysis, UUID parent, ObjectNode payload) {
    var id = UUID.randomUUID();
    var now = db.sql("SELECT clock_timestamp()").query(Timestamp.class).single().toInstant();
    var command =
        new CommandEnvelope<>(
            1,
            "dataset.apply",
            id.toString(),
            parent == null ? null : parent.toString(),
            now.toString(),
            now.plusSeconds(window).toString(),
            payload);
    db.sql(
            "INSERT INTO job(job_id,parent_job_id,project_id,analysis_id,job_type,status) VALUES(?,?,?,?,'DATASET_APPLY','QUEUED')")
        .params(id, parent, project, analysis)
        .update();
    db.sql(
            "INSERT INTO outbox(event_id,job_id,message_type,payload,worker_queue) VALUES(?,?,'dataset.apply',CAST(? AS jsonb),'ingestion')")
        .params(UUID.randomUUID(), id, json.writeValueAsString(command))
        .update();
    return id;
  }
}
