package com.weavo.control.collection.application;

import com.weavo.control.collection.infrastructure.SourceScheduler;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** 최초 수집 및 수동 요청과 분리해 공유 출처마다 등록 상태와 실행 시각을 관리한다. */
public class SourceSchedules {
  private static final Logger LOG = LoggerFactory.getLogger(SourceSchedules.class);
  private static final long PERIOD = 12 * 60 * 60;
  private static final String ACTIVE =
      """
      SELECT DISTINCT s.source_id FROM project_source s JOIN shared_source x USING(source_id)
      JOIN project p ON p.project_id=s.project_id
      WHERE x.status='ACTIVE' AND s.status='ACTIVE' AND p.status NOT IN ('DELETING','DELETE_FAILED')
      """;
  private final JdbcClient db;
  private final TransactionTemplate tx;
  private final SourceScheduler scheduler;

  public SourceSchedules(JdbcClient db, TransactionTemplate tx, SourceScheduler scheduler) {
    this.db = db;
    this.tx = tx;
    this.scheduler = scheduler;
  }

  public List<UUID> pending() {
    return db.sql(
            "WITH active AS ("
                + ACTIVE
                + """
                )
                SELECT COALESCE(a.source_id,c.source_id)
                FROM active a FULL JOIN collection_schedule c USING(source_id)
                WHERE (c.lease_until IS NULL OR c.lease_until<=clock_timestamp())
                  AND (c.source_id IS NULL OR c.next_check_at<=clock_timestamp() OR
                    (c.failures=0 AND (a.source_id IS NULL OR EXISTS (
                      SELECT 1 FROM project_source s WHERE s.source_id=a.source_id AND s.status='ACTIVE'
                        AND (s.next_scheduled_at IS NULL OR s.next_scheduled_at<=clock_timestamp())))))
                ORDER BY c.next_check_at NULLS FIRST,1 LIMIT 32
                """)
        .query(UUID.class)
        .list();
  }

  private record Claim(
      UUID source, UUID lease, Instant start, boolean registered, boolean active) {}

  public boolean reconcile(UUID source) {
    var claim = tx.execute(t -> reserve(source));
    if (claim == null) return false;
    String arn = null;
    try {
      if (claim.active()) arn = scheduler.ensure(source, claim.start(), claim.registered());
      else scheduler.remove(source);
    } catch (RuntimeException failure) {
      db.sql(
              """
              UPDATE collection_schedule SET lease_id=NULL, lease_until=NULL, failures=failures+1,
                next_check_at=clock_timestamp()+least(600,10*power(2,least(6,failures))) * interval '1 second'
              WHERE source_id=? AND lease_id=?
              """)
          .params(source, claim.lease())
          .update();
      LOG.warn("Schedule pending for source {} ({})", source, failure.getClass().getSimpleName());
      return false;
    }
    String confirmed = arn;
    return Boolean.TRUE.equals(tx.execute(t -> complete(claim, confirmed)));
  }

  private Claim reserve(UUID source) {
    boolean active =
        db.sql("SELECT EXISTS(" + ACTIVE + " AND s.source_id=?)")
            .param(source)
            .query(Boolean.class)
            .single();
    if (active) {
      // 분 단위로 분산하고, 재처리 때에도 같은 시작 시각을 사용한다.
      var first =
          Instant.now()
              .truncatedTo(ChronoUnit.MINUTES)
              .plus(2 + Math.floorMod(source.hashCode(), 719), ChronoUnit.MINUTES);
      db.sql(
              "INSERT INTO collection_schedule(source_id,start_at) VALUES(?,?) ON CONFLICT DO NOTHING")
          .params(source, Timestamp.from(first))
          .update();
    }
    var lease = UUID.randomUUID();
    return db.sql(
            """
            UPDATE collection_schedule SET lease_id=?,lease_until=clock_timestamp()+interval '90 seconds'
            WHERE source_id=? AND (lease_until IS NULL OR lease_until<=clock_timestamp())
            RETURNING start_at,schedule_arn IS NOT NULL
            """)
        .params(lease, source)
        .query((r, n) ->
            new Claim(source, lease, r.getTimestamp(1).toInstant(), r.getBoolean(2), active))
        .optional()
        .orElse(null);
  }

  private boolean complete(Claim claim, String arn) {
    if (!claim.active()) {
      if (db.sql("DELETE FROM collection_schedule WHERE source_id=? AND lease_id=?")
              .params(claim.source(), claim.lease())
              .update()
          != 1) return false;
      db.sql("UPDATE project_source SET next_scheduled_at=NULL WHERE source_id=?")
          .param(claim.source())
          .update();
      return true;
    }
    if (db.sql(
                """
                UPDATE collection_schedule SET schedule_arn=?,failures=0,lease_id=NULL,lease_until=NULL,
                  next_check_at=clock_timestamp()+interval '10 minutes' WHERE source_id=? AND lease_id=?
                """)
            .params(arn, claim.source(), claim.lease())
            .update()
        != 1) return false;
    var now = Instant.now();
    long elapsed = now.getEpochSecond() - claim.start().getEpochSecond();
    var next =
        elapsed < 0 ? claim.start() : claim.start().plusSeconds((elapsed / PERIOD + 1) * PERIOD);
    db.sql(
            """
            UPDATE project_source SET next_scheduled_at=CASE WHEN status='ACTIVE' THEN CAST(? AS timestamptz) END
            WHERE source_id=?
            """)
        .params(Timestamp.from(next), claim.source())
        .update();
    return true;
  }
}
