package com.weavo.ingestion.messaging.infrastructure;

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
  private final UUID project = UUID.randomUUID();

  @Test
  void rollsBackStateReceiptAndOutboxTogether() {
    try {
      seed();
      assertThatThrownBy(() ->
              transactions.executeWithoutResult(tx -> {
                assertThat(claim()).isOne();
                db.update(
                    "update project_data_state set dataset_revision=dataset_revision+1 where project_id=?",
                    project);
                appendOutbox();
                throw new IllegalStateException("abort before commit");
              }))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("abort before commit");
      assertThat(countReceipts()).isZero();
      assertThat(countPublishedWork()).isZero();
      assertThat(
              db.queryForObject(
                  "select dataset_revision from project_data_state where project_id=?",
                  Long.class,
                  project))
          .isZero();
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
    db.update(
        "insert into project_data_state(project_id,write_state) values (?,'ACTIVE')", project);
  }

  private int claim() {
    return db.update(
        "insert into ingestion_receipt(job_id,project_id,status,operation_or_mode,request_hash) values (?,?,'SUCCEEDED','APPEND','test-hash') on conflict(job_id) do nothing",
        job,
        project);
  }

  private void appendOutbox() {
    var msg = Messages.example("ingestion.completed");
    msg.put("job_id", job.toString());
    var id = event;
    msg.put("event_id", id.toString());
    ((tools.jackson.databind.node.ObjectNode) msg.get("payload"))
        .put("project_id", project.toString());
    db.update(
        "insert into result_outbox(event_id,job_id,message_type,payload) values (?,?,?,?::jsonb)",
        id,
        job,
        msg.path("event_type").stringValue(),
        msg.toString());
  }

  private int countReceipts() {
    return db.queryForObject(
        "select count(*) from ingestion_receipt where job_id=?", Integer.class, job);
  }

  private int countPublishedWork() {
    return db.queryForObject(
        "select count(*) from result_outbox where job_id=? and published_at is null",
        Integer.class,
        job);
  }

  private void cleanup() {
    db.update("delete from result_outbox where job_id=?", job);
    db.update("delete from ingestion_receipt where job_id=?", job);
    db.update("delete from project_data_state where project_id=?", project);
  }
}
