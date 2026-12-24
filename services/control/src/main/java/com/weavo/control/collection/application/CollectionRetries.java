package com.weavo.control.collection.application;

import com.weavo.control.collection.domain.CollectionCompletion;
import com.weavo.control.job.application.JobLedger;
import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 확정된 실패 뒤 한 번만 새 수집을 만든다. 미확정 명령 재전달은 Outbox에서 처리한다. */
@Service
public class CollectionRetries {
  static final Set<String> TRANSIENT =
      Set.of("SITE_UNAVAILABLE", "BROWSER_FAILED", "SNAPSHOT_WRITE_FAILED");
  private final JdbcClient db;
  private final JobLedger ledger;

  public CollectionRetries(JdbcClient db, JobLedger ledger) {
    this.db = db;
    this.ledger = ledger;
  }

  private record Original(
      UUID project, UUID analysis, String parent, Instant now, Instant deadline) {}

  @Transactional(propagation = Propagation.MANDATORY)
  public boolean enqueue(CollectionCompletion result, JsonNode request, JsonNode error) {
    if (!"FAILED".equals(result.status())
        || !"TECHNICAL_FAILURE".equals(result.reason())
        || !result.snapshot().isNull()
        || !transientError(error)) return false;
    for (var row : result.results().values()) {
      var failure = row.path("error");
      if (!"FAILED".equals(row.path("status").asString(""))
          || row.get("can_ingest").booleanValue()
          || (!failure.isNull()
              && (!transientError(failure) || !failure.get("code").equals(error.get("code")))))
        return false;
    }
    var original =
        db.sql(
                """
                SELECT j.project_id, j.analysis_id, j.parent_job_id, clock_timestamp(), j.run_deadline
                FROM job j WHERE j.job_id=? AND j.accepted_event_id=? AND j.run_deadline IS NOT NULL
                  AND NOT EXISTS (SELECT 1 FROM collection_retry r WHERE r.retry_job_id=j.job_id)
                """)
            .params(result.job(), result.event())
            .query((r, n) ->
                new Original(
                    r.getObject(1, UUID.class),
                    r.getObject(2, UUID.class),
                    r.getString(3),
                    r.getTimestamp(4).toInstant(),
                    r.getTimestamp(5).toInstant()))
            .optional()
            .orElse(null);
    if (original == null) return false;
    var elapsed = Duration.between(result.started(), result.finished());
    long seconds =
        Math.min(
            Duration.ofSeconds(request.get("max_duration_seconds").intValue())
                .minus(elapsed)
                .getSeconds(),
            Duration.between(original.now(), original.deadline()).getSeconds());
    if (seconds < 1) return false;

    var next = UUID.randomUUID();
    var payload = ((ObjectNode) request).deepCopy().put("max_duration_seconds", (int) seconds);
    ledger.enqueue(
        original.project(),
        result.source(),
        original.analysis(),
        new CommandEnvelope<>(
            1,
            "collection.execute",
            next.toString(),
            original.parent(),
            original.now().toString(),
            original.now().plusSeconds(seconds).toString(),
            payload));
    db.sql("INSERT INTO collection_retry(original_job_id,retry_job_id) VALUES(?,?)")
        .params(result.job(), next)
        .update();
    db.sql(
            """
            INSERT INTO job_project_result(job_id,project_source_id,status)
            SELECT ?,project_source_id,'QUEUED' FROM job_project_result WHERE job_id=?
            """)
        .params(next, result.job())
        .update();
    db.sql(
            "UPDATE job_execution_link SET collection_job_id=?,status='QUEUED' WHERE collection_job_id=?")
        .params(next, result.job())
        .update();
    db.sql("UPDATE collection_schedule_slot SET collection_job_id=? WHERE collection_job_id=?")
        .params(next, result.job())
        .update();
    if ("RECOVERY".equals(request.path("execution_reason").asString(""))) {
      db.sql(
              "UPDATE source_repair SET recovery_job_id=? WHERE recovery_job_id=? AND status='COLLECTING'")
          .params(next, result.job())
          .update();
    }
    return true;
  }

  private static boolean transientError(JsonNode error) {
    return TRANSIENT.contains(error.path("code").asString(""))
        && error.path("retryable").isBoolean()
        && error.get("retryable").booleanValue();
  }
}
