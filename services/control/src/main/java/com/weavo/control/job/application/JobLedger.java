package com.weavo.control.job.application;

import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Called in the producer's business transaction, before any network I/O. */
@Service
public class JobLedger {
  private final JdbcClient db;
  private final ObjectMapper json;

  public JobLedger(JdbcClient db, ObjectMapper json) {
    this.db = db;
    this.json = json;
  }

  @Transactional
  public void enqueue(
      UUID projectId, UUID sourceId, UUID analysisId, CommandEnvelope<JsonNode> command) {
    var id = UUID.fromString(command.jobId());
    var start = Instant.parse(command.requestedAt());
    var end = Instant.parse(command.expiresAt());
    var payload = command.payload();
    var duration = payload.path("max_duration_seconds");
    if (command.formatVersion() != 1
        || !end.isAfter(start)
        || !duration.canConvertToInt()
        || !duration.isIntegralNumber()
        || duration.intValue() < 1) {
      throw new IllegalArgumentException("Invalid worker command timing");
    }
    String kind;
    String queue;
    switch (command.commandType()) {
      case "analysis.execute" -> {
        kind = "ANALYSIS";
        queue = "analysis";
      }
      case "collection.execute" -> {
        kind = "COLLECTION";
        queue =
            switch (payload.path("execution_reason").asString("")) {
              case "SCHEDULED" -> "scheduled";
              case "INITIAL", "MANUAL", "REVISION", "RECOVERY" -> "priority";
              default -> throw new IllegalArgumentException("Invalid collection reason");
            };
      }
      default -> throw new IllegalArgumentException("Unsupported worker command");
    }
    db.sql(
            """
            INSERT INTO job(job_id,parent_job_id,project_id,source_id,analysis_id,job_type,status,start_deadline,run_seconds)
            VALUES (?,CAST(? AS uuid),?,?,?,?,'QUEUED',?,?)
            """)
        .param(id)
        .param(command.parentJobId())
        .param(projectId)
        .param(sourceId)
        .param(analysisId)
        .param(kind)
        .param(java.sql.Timestamp.from(end))
        .param(duration.intValue())
        .update();
    db.sql(
            """
            INSERT INTO outbox(event_id,job_id,message_type,payload,worker_queue)
            VALUES (?,?,?,CAST(? AS jsonb),?)
            """)
        .params(
            UUID.randomUUID(), id, command.commandType(), json.writeValueAsString(command), queue)
        .update();
  }
}
