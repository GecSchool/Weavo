package com.weavo.control.job.infrastructure;

import com.weavo.control.collection.application.InitialChangeResults;
import com.weavo.control.collection.infrastructure.CollectionInputs;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.exception.SdkException;

@Service
public class OutboxPublisher {
  private static final Logger LOG = LoggerFactory.getLogger(OutboxPublisher.class);
  private final JdbcClient db;
  private final TransactionTemplate transactions;
  private final WorkerCommandSender sender;
  private final InitialChangeResults changes;
  private final CollectionInputs inputs;
  private final int redelivery;

  public OutboxPublisher(
      JdbcClient db,
      TransactionTemplate transactions,
      WorkerCommandSender sender,
      InitialChangeResults changes,
      CollectionInputs inputs,
      @Value("${weavo.jobs.redelivery-seconds:60}") int redelivery) {
    if (redelivery < 1) throw new IllegalArgumentException("Redelivery interval must be positive");
    this.db = db;
    this.transactions = transactions;
    this.sender = sender;
    this.changes = changes;
    this.inputs = inputs;
    this.redelivery = redelivery;
  }

  private record Pending(
      UUID job,
      UUID event,
      String queue,
      String body,
      int attempt,
      boolean expired,
      boolean initialRetry) {}

  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  public boolean publishNext() {
    var command = transactions.execute(tx -> reserve());
    if (command == null) return false;
    if (command.expired()) return true;
    if (command.initialRetry() && !stillPending(command)) return true;
    try {
      sender.send(command.queue(), command.body());
    } catch (SdkException unavailable) {
      db.sql(
              """
              UPDATE outbox SET next_attempt_at=clock_timestamp()+
                least(60,power(2,least(attempts-1,6))::int)*interval '1 second'
              WHERE event_id=? AND attempts=?
              """)
          .params(command.event(), command.attempt())
          .update();
      LOG.warn("Worker command send failed; retry scheduled for job {}", command.job());
      return true;
    }
    // A late response from an older dispatcher must not overwrite a newer reservation.
    db.sql(
            """
            UPDATE outbox SET published_at=clock_timestamp(),
              next_attempt_at=clock_timestamp()+? * interval '1 second'
            WHERE event_id=? AND attempts=?
            """)
        .params(redelivery, command.event(), command.attempt())
        .update();
    return true;
  }

  @Transactional
  public boolean inspectDeadLetter(UUID job, String raw) {
    var row =
        db.sql(
                """
                SELECT j.status, j.lease_expires_at, j.start_deadline, o.payload=CAST(? AS jsonb),
                       o.worker_queue='ingestion'
                FROM job j JOIN outbox o USING(job_id)
                WHERE j.job_id=? AND o.worker_queue IS NOT NULL FOR UPDATE OF j,o
                """)
            .params(raw, job)
            .query((r, n) ->
                new DeadLetter(
                    r.getString(1),
                    r.getTimestamp(2),
                    r.getTimestamp(3),
                    r.getBoolean(4),
                    r.getBoolean(5)))
            .optional();
    if (row.isEmpty() || !row.get().matches()) return false;
    var current = row.get();
    if (!java.util.Set.of("QUEUED", "RUNNING").contains(current.status())) return true;
    var now = db.sql("SELECT clock_timestamp()").query(java.sql.Timestamp.class).single();
    if (current.lease() != null && current.lease().after(now)) return true;
    // Ingestion checks the stored receipt before the command deadline. Even an expired original
    // must be deliverable again when its first response may have been lost.
    if (!current.ingestion() && current.deadline() == null) return false;
    if (!current.ingestion() && !current.deadline().after(now)) expire(job);
    else
      db.sql(
              "UPDATE outbox SET next_attempt_at=clock_timestamp() WHERE job_id=? AND worker_queue IS NOT NULL")
          .param(job)
          .update();
    return true;
  }

  private record DeadLetter(
      String status,
      java.sql.Timestamp lease,
      java.sql.Timestamp deadline,
      boolean matches,
      boolean ingestion) {}

  private boolean stillPending(Pending command) {
    var before =
        changes.pendingPreparation(
            command.job(), command.event(), command.attempt(), command.body());
    if (before.isEmpty()) return false;
    var expected = before.get();
    try {
      if (!inputs.matchesPreparedV1(expected.project(), expected.schema()))
        LOG.warn("Prepared definition differs from the approval for job {}", command.job());
    } catch (IllegalStateException | IllegalArgumentException unavailable) {
      LOG.warn("Cannot confirm prepared definition for job {}", command.job());
    }
    // 조회에는 change_job_id가 없다. 일치하거나 조회할 수 없어도 원본으로 receipt만 재요청한다.
    return before.equals(
        changes.pendingPreparation(
            command.job(), command.event(), command.attempt(), command.body()));
  }

  private Pending reserve() {
    var command =
        db.sql(
                """
                SELECT j.job_id,o.event_id,o.worker_queue,o.payload::text,o.attempts+1,
                    j.start_deadline<=clock_timestamp() AS expired,
                    o.attempts>0 AND o.message_type='schema.prepare'
                      AND o.payload->'payload'->'schema_version'='1'::jsonb AS initial_retry
                FROM job j JOIN outbox o USING(job_id)
                WHERE o.worker_queue IS NOT NULL AND j.status IN ('QUEUED','RUNNING')
                  AND (j.lease_expires_at IS NULL OR j.lease_expires_at<=clock_timestamp())
                  AND (o.next_attempt_at<=clock_timestamp() OR j.start_deadline<=clock_timestamp())
                ORDER BY o.next_attempt_at,o.event_id LIMIT 1 FOR UPDATE OF j,o SKIP LOCKED
                """)
            .query((rs, n) ->
                new Pending(
                    rs.getObject(1, UUID.class),
                    rs.getObject(2, UUID.class),
                    rs.getString(3),
                    rs.getString(4),
                    rs.getInt(5),
                    rs.getBoolean(6),
                    rs.getBoolean(7)))
            .optional()
            .orElse(null);
    if (command == null) return null;
    if (command.expired()) {
      expire(command.job());
    } else {
      // Longer than the sender's combined SDK timeouts. Recover even if the process exits mid-send.
      db.sql(
              "UPDATE outbox SET attempts=?,next_attempt_at=clock_timestamp()+interval '30 seconds' WHERE event_id=?")
          .params(command.attempt(), command.event())
          .update();
    }
    return command;
  }

  private void expire(UUID job) {
    db.sql(
            "UPDATE job SET status='FAILED',completed_at=clock_timestamp(),active_attempt_id=NULL,lease_expires_at=NULL WHERE job_id=?")
        .param(job)
        .update();
    db.sql(
            """
            UPDATE source_validation SET validation_status='UNVERIFIABLE',result_status='FAILED',
              result_error='{"code":"TECHNICAL_FAILURE","message":"검증 작업이 만료되었습니다.","details":{}}'::jsonb
            WHERE result_job_id=? AND validation_status='PENDING'
            """)
        .param(job)
        .update();
  }
}
