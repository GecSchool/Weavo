package com.weavo.control.job.application;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkerLeases {
  public record Claim(String status, Instant leaseExpiresAt) {}

  private record Job(
      String status, UUID owner, Instant expiry, Instant startDeadline, int runSeconds) {}

  private final JdbcClient db;
  private final int leaseSeconds;

  public WorkerLeases(JdbcClient db, @Value("${weavo.jobs.lease-seconds:30}") int seconds) {
    if (seconds < 1) throw new IllegalArgumentException("Lease must be positive");
    this.db = db;
    this.leaseSeconds = seconds;
  }

  @Transactional
  public Claim claim(String kind, UUID jobId, UUID attempt) {
    var locked =
        db.sql(
                """
                SELECT status,active_attempt_id,lease_expires_at,start_deadline,run_seconds FROM job
                WHERE job_id=? AND job_type=? AND start_deadline IS NOT NULL FOR UPDATE
                """)
            .params(jobId, kind)
            .query((rs, n) -> {
              var expiry = rs.getTimestamp("lease_expires_at");
              return new Job(
                  rs.getString("status"),
                  rs.getObject("active_attempt_id", UUID.class),
                  expiry == null ? null : expiry.toInstant(),
                  rs.getTimestamp("start_deadline").toInstant(),
                  rs.getInt("run_seconds"));
            })
            .optional();
    var job = locked.orElseThrow();
    if (!job.status.equals("QUEUED") && !job.status.equals("RUNNING"))
      return new Claim("TERMINAL", null);
    // Sample DB time after obtaining the row lock, including time spent waiting.
    var now = db.sql("SELECT clock_timestamp()").query(Timestamp.class).single().toInstant();
    if (job.status.equals("RUNNING") && job.expiry != null && job.expiry.isAfter(now))
      return new Claim(attempt.equals(job.owner) ? "ACQUIRED" : "BUSY", job.expiry);
    if (!now.isBefore(job.startDeadline)) return new Claim("EXPIRED", null);
    if (db.sql("INSERT INTO worker_attempt(job_id,attempt_id) VALUES (?,?) ON CONFLICT DO NOTHING")
            .params(jobId, attempt)
            .update()
        == 0) return new Claim("EXPIRED", null);
    var lease = now.plusSeconds(Math.min(leaseSeconds, job.runSeconds));
    db.sql(
            """
            UPDATE job SET status='RUNNING', started_at=coalesce(started_at,?), active_attempt_id=?,
              lease_expires_at=?, run_deadline=? WHERE job_id=?
            """)
        .params(
            Timestamp.from(now),
            attempt,
            Timestamp.from(lease),
            Timestamp.from(now.plusSeconds(job.runSeconds)),
            jobId)
        .update();
    return new Claim("ACQUIRED", lease);
  }

  @Transactional
  public Instant heartbeat(String kind, UUID jobId, UUID attempt) {
    // A blocked heartbeat must recheck time after the other transaction releases the lock.
    if (db.sql(
            "SELECT job_id FROM job WHERE job_id=? AND job_type=? AND active_attempt_id=? FOR UPDATE")
        .params(jobId, kind, attempt)
        .query(UUID.class)
        .optional()
        .isEmpty()) return null;
    return db.sql(
            """
            UPDATE job SET lease_expires_at=least(run_deadline, clock_timestamp() + ? * interval '1 second')
            WHERE job_id=? AND status='RUNNING' AND lease_expires_at>clock_timestamp() AND run_deadline>clock_timestamp()
            RETURNING lease_expires_at
            """)
        .params(leaseSeconds, jobId)
        .query(Timestamp.class)
        .optional()
        .map(Timestamp::toInstant)
        .orElse(null);
  }
}
