package com.weavo.control.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.weavo.control.job.application.JobLedger;
import com.weavo.control.job.application.WorkerLeases;
import com.weavo.control.job.infrastructure.OutboxPublisher;
import com.weavo.control.job.infrastructure.WorkerCommandSender;
import com.weavo.worker.infrastructure.ControlAttemptClient;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.core.exception.SdkClientException;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "WEAVO_ANALYSIS_SERVICE_TOKEN=worker-analysis",
      "WEAVO_CRAWLER_SERVICE_TOKEN=worker-crawler"
    })
class WorkerDispatchTest {
  @Autowired JobLedger ledger;
  @Autowired OutboxPublisher publisher;
  @Autowired WorkerLeases leases;
  @Autowired JdbcClient db;
  @Autowired TransactionTemplate transactions;
  @Autowired ObjectMapper json;
  @MockitoBean WorkerCommandSender sender;
  @LocalServerPort int port;

  @Test
  void rollbackLeavesNoJobOrOutbox() {
    var job = UUID.randomUUID();
    transactions.executeWithoutResult(tx -> {
      ledger.enqueue(null, null, null, WorkerJobProbe.command(job, "analysis.execute"));
      assertThat(publisher.publishNext()).isFalse();
      verifyNoInteractions(sender);
      tx.setRollbackOnly();
    });
    for (String table : java.util.List.of("job", "outbox"))
      assertThat(
              db.sql("SELECT count(*) FROM " + table + " WHERE job_id=?")
                  .param(job)
                  .query(Integer.class)
                  .single())
          .isZero();
  }

  @Test
  void retriesOriginalBodyAndStopsAfterDeadline() {
    var job = UUID.randomUUID();
    try {
      var command = WorkerJobProbe.command(job, "collection.execute");
      ledger.enqueue(null, null, null, command);
      var sent = ArgumentCaptor.forClass(String.class);
      doThrow(SdkClientException.create("simulated outage"))
          .doNothing()
          .when(sender)
          .send(eq("scheduled"), anyString());
      assertThat(publisher.publishNext()).isTrue();
      assertThat(
              db.sql("SELECT published_at IS NULL AND attempts=1 FROM outbox WHERE job_id=?")
                  .param(job)
                  .query(Boolean.class)
                  .single())
          .isTrue();
      makeDue(job);
      assertThat(publisher.publishNext()).isTrue();
      assertThat(leases.claim("COLLECTION", job, UUID.randomUUID()).status()).isEqualTo("ACQUIRED");
      makeDue(job);
      assertThat(publisher.publishNext()).isFalse();
      db.sql("UPDATE job SET lease_expires_at=clock_timestamp() WHERE job_id=?")
          .param(job)
          .update();
      assertThat(publisher.publishNext()).isTrue();
      verify(sender, times(3)).send(eq("scheduled"), sent.capture());
      for (var body : sent.getAllValues())
        assertThat(json.readTree(body)).isEqualTo(json.valueToTree(command));
      db.sql("UPDATE job SET start_deadline=clock_timestamp() WHERE job_id=?").param(job).update();
      assertThat(publisher.publishNext()).isTrue();
      verifyNoMoreInteractions(sender);
      assertThat(
              db.sql("SELECT status FROM job WHERE job_id=?")
                  .param(job)
                  .query(String.class)
                  .single())
          .isEqualTo("FAILED");
    } finally {
      cleanup(job);
    }
  }

  @Test
  void realWorkerClientEnforcesIdentityAndRunDeadline() throws Exception {
    var job = UUID.randomUUID();
    var attempt = UUID.randomUUID();
    ledger.enqueue(null, null, null, WorkerJobProbe.command(job, "analysis.execute"));
    try (var worker = client("worker-analysis");
        var crawler = client("worker-crawler");
        var stranger = client("unrelated")) {
      org.assertj.core.api.Assertions.assertThatThrownBy(() -> stranger.claim(job, attempt))
          .isInstanceOf(ControlAttemptClient.ControlFailure.class)
          .hasMessageContaining("401");
      org.assertj.core.api.Assertions.assertThatThrownBy(() -> crawler.claim(job, attempt))
          .isInstanceOf(ControlAttemptClient.ControlFailure.class)
          .hasMessageContaining("404");
      assertThat(worker.claim(job, attempt).status())
          .isEqualTo(ControlAttemptClient.Status.ACQUIRED);
      db.sql(
              "UPDATE job SET start_deadline=clock_timestamp(),run_deadline=clock_timestamp()+interval '10 seconds' WHERE job_id=?")
          .param(job)
          .update();
      var expiry = worker.heartbeat(job, attempt);
      assertThat(expiry)
          .isEqualTo(
              db.sql("SELECT run_deadline FROM job WHERE job_id=?")
                  .param(job)
                  .query(java.sql.Timestamp.class)
                  .single()
                  .toInstant());
      assertThat(crawler.heartbeat(job, attempt)).isNull();
      db.sql(
              "UPDATE job SET run_deadline=clock_timestamp(),lease_expires_at=clock_timestamp() WHERE job_id=?")
          .param(job)
          .update();
      assertThat(worker.heartbeat(job, attempt)).isNull();
      assertThat(worker.claim(job, UUID.randomUUID()).status())
          .isEqualTo(ControlAttemptClient.Status.EXPIRED);
    } finally {
      cleanup(job);
    }
  }

  @Test
  void ingestionDeadLetterResendsTheSameExpiredCommandToReadItsReceipt() {
    var job = UUID.randomUUID();
    var body =
        com.weavo.testing.Messages.example(
                "ingestion.execute", java.time.Instant.now().minusSeconds(601))
            .put("job_id", job.toString())
            .put("expires_at", java.time.Instant.now().minusSeconds(1).toString());
    try {
      db.sql("INSERT INTO job(job_id,job_type,status) VALUES(?,'INGESTION','QUEUED')")
          .param(job)
          .update();
      db.sql(
              """
              INSERT INTO outbox(event_id,job_id,message_type,payload,worker_queue,next_attempt_at)
              VALUES(?,?,'ingestion.execute',CAST(? AS jsonb),'ingestion',clock_timestamp()+interval '1 hour')
              """)
          .params(UUID.randomUUID(), job, body.toString())
          .update();
      assertThat(publisher.publishNext()).isFalse();
      assertThat(publisher.inspectDeadLetter(job, body.toString())).isTrue();
      assertThat(publisher.publishNext()).isTrue();
      var sent = ArgumentCaptor.forClass(String.class);
      verify(sender).send(eq("ingestion"), sent.capture());
      assertThat(json.readTree(sent.getValue())).isEqualTo(body);
      assertThat(publisher.publishNext()).isFalse();
    } finally {
      cleanup(job);
    }
  }

  private void cleanup(UUID job) {
    transactions.executeWithoutResult(tx -> {
      for (String table : java.util.List.of("worker_attempt", "outbox", "job"))
        db.sql("DELETE FROM " + table + " WHERE job_id=?").param(job).update();
    });
  }

  private void makeDue(UUID job) {
    db.sql("UPDATE outbox SET next_attempt_at=clock_timestamp() WHERE job_id=?")
        .param(job)
        .update();
  }

  private ControlAttemptClient client(String token) {
    return new ControlAttemptClient("http://127.0.0.1:" + port, token, Duration.ofSeconds(5), true);
  }
}
