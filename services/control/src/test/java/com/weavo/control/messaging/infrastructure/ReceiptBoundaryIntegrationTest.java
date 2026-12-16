package com.weavo.control.messaging.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.weavo.testing.Messages;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** `11.2, `15.19. 실제 마이그레이션의 제약과 트랜잭션 경계만 검증한다. */
@SpringBootTest
class ReceiptBoundaryIntegrationTest {
  @Autowired JdbcTemplate db;
  @Autowired TransactionTemplate transactions;
  private final UUID job = UUID.randomUUID();
  private final UUID event = UUID.randomUUID();
  private final UUID attempt = UUID.randomUUID();

  @Test
  void rollsBackStateReceiptAndOutboxTogether() {
    try {
      seed();
      assertThatThrownBy(() ->
              transactions.executeWithoutResult(tx -> {
                assertThat(claim()).isOne();
                db.update(
                    "update job set status='SUCCEEDED', accepted_event_id=? where job_id=?",
                    event,
                    job);
                appendOutbox();
                throw new IllegalStateException("abort before commit");
              }))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("abort before commit");
      assertThat(countReceipts()).isZero();
      assertThat(countPublishedWork()).isZero();
      assertThat(db.queryForObject("select status from job where job_id=?", String.class, job))
          .isEqualTo("RUNNING");
    } finally {
      cleanup();
    }
  }

  @Test
  void onlyOneConcurrentDeliveryCanClaimTheSameIdentity() throws Exception {
    var barrier = new CyclicBarrier(2);
    try (var pool = Executors.newFixedThreadPool(2)) {
      seed();
      java.util.concurrent.Callable<Integer> delivery =
          () -> {
            barrier.await(5, TimeUnit.SECONDS);
            return transactions.execute(tx -> {
              int count = claim();
              if (count == 1) appendOutbox();
              return count;
            });
          };
      var a = pool.submit(delivery);
      var b = pool.submit(delivery);
      assertThat(a.get(10, TimeUnit.SECONDS) + b.get(10, TimeUnit.SECONDS)).isOne();
      assertThat(countReceipts()).isOne();
      assertThat(countPublishedWork()).isOne();
    } finally {
      cleanup();
    }
  }

  private void seed() {
    db.update("insert into job(job_id,job_type,status) values (?,'COLLECTION','RUNNING')", job);
  }

  private int claim() {
    return db.update(
        "insert into received_event(event_id,job_id,attempt_id) values (?,?,?) on conflict(event_id) do nothing",
        event,
        job,
        attempt);
  }

  private void appendOutbox() {
    var msg = Messages.example("collection.execute");
    msg.put("job_id", job.toString());
    var id = UUID.randomUUID();
    db.update(
        "insert into outbox(event_id,job_id,message_type,payload) values (?,?,?,?::jsonb)",
        id,
        job,
        msg.path("command_type").stringValue(),
        msg.toString());
  }

  private int countReceipts() {
    return db.queryForObject(
        "select count(*) from received_event where event_id=?", Integer.class, event);
  }

  private int countPublishedWork() {
    return db.queryForObject(
        "select count(*) from outbox where job_id=? and published_at is null", Integer.class, job);
  }

  private void cleanup() {
    db.update("delete from outbox where job_id=?", job);
    db.update("delete from received_event where job_id=?", job);
    db.update("delete from job where job_id=?", job);
  }
}
