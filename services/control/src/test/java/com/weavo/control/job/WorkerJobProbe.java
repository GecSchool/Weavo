package com.weavo.control.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.weavo.control.job.application.JobLedger;
import com.weavo.testing.Messages;
import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public record WorkerJobProbe(JobLedger ledger, JdbcClient db, MockMvc mvc, ObjectMapper json) {
  public static CommandEnvelope<JsonNode> command(UUID job, String type) {
    var now = Instant.now();
    var payload = Messages.example(type, now).get("payload");
    return new CommandEnvelope<>(
        1, type, job.toString(), null, now.toString(), now.plusSeconds(300).toString(), payload);
  }

  private UUID create() {
    var job = UUID.randomUUID();
    ledger.enqueue(null, null, null, command(job, "analysis.execute"));
    return job;
  }

  private JsonNode claim(UUID job, UUID attempt) throws Exception {
    var res =
        mvc.perform(
                post("/internal/v1/jobs/{j}/attempts:claim", job)
                    .header("Authorization", "Bearer analysis-test")
                    .contentType("application/json")
                    .content(json.writeValueAsBytes(Map.of("attempt_id", attempt))))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse();
    return json.readTree(res.getContentAsByteArray());
  }

  private void cleanup(UUID job) {
    for (String table : List.of("worker_attempt", "outbox", "job"))
      db.sql("DELETE FROM " + table + " WHERE job_id=?").param(job).update();
  }

  public Object claimRace(JsonNode input) throws Exception {
    var job = create();
    int count = input.get("concurrentAttempts").intValue();
    var gate = new CyclicBarrier(count);
    try (var pool = Executors.newFixedThreadPool(count)) {
      var calls = new ArrayList<Future<String>>();
      for (int i = 0; i < count; i++)
        calls.add(
            pool.submit(() -> {
              gate.await(10, TimeUnit.SECONDS);
              return claim(job, UUID.randomUUID()).get("status").stringValue();
            }));
      var decisions = new ArrayList<String>();
      for (var call : calls) decisions.add(call.get(15, TimeUnit.SECONDS));
      return Map.of(
          "owners",
          Collections.frequency(decisions, "ACQUIRED"),
          "busy",
          Collections.frequency(decisions, "BUSY"));
    } finally {
      cleanup(job);
    }
  }

  public Object deadline(
      JsonNode input, com.weavo.control.job.infrastructure.OutboxPublisher publisher)
      throws Exception {
    var job = create();
    try {
      claim(job, UUID.randomUUID());
      db.sql(
              "UPDATE job SET lease_expires_at=clock_timestamp() + ? * interval '1 second', start_deadline=clock_timestamp() + ? * interval '1 second' WHERE job_id=?")
          .params(
              input.get("leaseExpired").asBoolean() ? -1 : 30,
              input.get("withinDeadline").asBoolean() ? 30 : -1,
              job)
          .update();
      assertThat(publisher.publishNext()).isTrue();
      return Map.of(
          "requeues",
          db.sql("SELECT attempts FROM outbox WHERE job_id=?")
              .param(job)
              .query(Integer.class)
              .single(),
          "finished",
          db.sql("SELECT completed_at IS NOT NULL AND status='FAILED' FROM job WHERE job_id=?")
              .param(job)
              .query(Boolean.class)
              .single());
    } finally {
      cleanup(job);
    }
  }

  public Object staleHeartbeat(JsonNode input) throws Exception {
    var job = create();
    var attempts = Map.of("A", UUID.randomUUID(), "B", UUID.randomUUID());
    try {
      var first = claim(job, attempts.get("A"));
      assertThat(first).isEqualTo(claim(job, attempts.get("A")));
      db.sql("UPDATE job SET lease_expires_at=clock_timestamp() WHERE job_id=?")
          .param(job)
          .update();
      assertThat(
              claim(job, attempts.get(input.get("current").stringValue()))
                  .get("status")
                  .stringValue())
          .isEqualTo("ACQUIRED");
      var response =
          mvc.perform(
                  post(
                          "/internal/v1/jobs/{j}/attempts/{a}:heartbeat",
                          job,
                          attempts.get(input.get("heartbeat").stringValue()))
                      .header("Authorization", "Bearer analysis-test")
                      .contentType("application/json")
                      .content("{}"))
              .andExpect(status().isConflict())
              .andReturn()
              .getResponse();
      return Map.of("extended", response.getStatus() == 200);
    } finally {
      cleanup(job);
    }
  }
}
