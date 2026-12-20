package com.weavo.control.analysis;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.weavo.control.analysis.application.*;
import com.weavo.control.analysis.infrastructure.AnalysisObjects;
import com.weavo.control.job.application.*;
import com.weavo.testing.*;
import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

public record AnalysisResultProbe(
    JdbcClient db,
    JobLedger ledger,
    WorkerLeases leases,
    InitialAnalysisResults results,
    AnalysisCandidateQuery query,
    AnalysisObjects objects,
    TransactionTemplate tx) {
  private static final UUID JOB = UUID.fromString("4ad6b0fb-6031-4c38-a8a9-7f52185a6601");

  public Object observe(JsonNode input) {
    return tx.execute(t -> {
      t.setRollbackOnly();
      return exercise(input);
    });
  }

  private Object exercise(JsonNode input) {
    var event = Messages.example("analysis.completed");
    event.put("job_id", JOB.toString());
    event.put("event_id", UUID.randomUUID().toString());
    var payload = (ObjectNode) event.get("payload");
    var project = UUID.fromString(payload.get("project_id").stringValue());
    var analysis = UUID.fromString(payload.get("analysis_id").stringValue());
    var attempt = UUID.fromString(payload.get("attempt_id").stringValue());
    var owner = UUID.randomUUID();
    var command = Messages.example("analysis.execute", Instant.now());
    var target = (ObjectNode) command.get("payload");
    var template = (ObjectNode) target.get("sources").get(0);
    var targets = target.putArray("sources");
    var rows = payload.withArray("source_results");
    var good = (ObjectNode) rows.get(0).deepCopy();
    rows.removeAll();
    int ok = input.path("succeeded").asInt(1), bad = input.path("failed").asInt(0);
    db.sql(
            "INSERT INTO project(project_id,owner_id,name,collection_purpose,email_enabled,status,current_job_id,current_analysis_id) VALUES (?,?,'p','목적',false,'ANALYZING',?,?)")
        .params(project, owner, JOB, analysis)
        .update();
    db.sql(
            "INSERT INTO analysis(analysis_id,project_id,mode,current_revision,status) VALUES (?,?,'INITIAL',1,'RUNNING')")
        .params(analysis, project)
        .update();
    for (int i = 0; i < ok + bad; i++) {
      String id =
          i == 0 ? template.get("project_source_id").stringValue() : UUID.randomUUID().toString();
      targets.add(template.deepCopy().put("project_source_id", id));
      db.sql(
              "INSERT INTO project_source(project_source_id,project_id,submitted_list_url,status) VALUES (?,?,'https://school.example/notices','PENDING')")
          .params(UUID.fromString(id), project)
          .update();
      if (i < ok) rows.add(good);
      else {
        var fail =
            rows.addObject()
                .put("project_source_id", id)
                .put("status", "FAILED")
                .put("validation_status", "UNVERIFIABLE");
        fail.putNull("intermediate_ref");
        fail.putNull("sample_ref");
        var err =
            fail.putObject("error").put("code", "TECHNICAL_FAILURE").put("message", "internal");
        err.putObject("details");
      }
    }
    if (ok == 0) {
      payload.putNull("candidate");
      payload.putNull("recommendation_sample_count");
      payload.set("error", rows.get(0).get("error"));
    }
    payload.put("status", ok == 0 ? "FAILED" : bad > 0 ? "PARTIAL" : "SUCCEEDED");
    ledger.enqueue(
        project,
        null,
        analysis,
        new CommandEnvelope<>(
            1,
            "analysis.execute",
            JOB.toString(),
            null,
            command.get("requested_at").stringValue(),
            command.get("expires_at").stringValue(),
            target));
    leases.claim("ANALYSIS", JOB, attempt);
    var reads = new AtomicInteger();
    doAnswer(
            call -> {
              JsonNode ref = call.getArgument(0);
              String key = call.getArgument(1);
              assertThat(ref.get("key").stringValue()).isEqualTo(key);
              if (key.endsWith("sample.json")) {
                reads.incrementAndGet();
                var body = StorageExamples.samples().getFirst();
                if (!input.path("sampleAttemptMatches").asBoolean(true))
                  body.put("attempt_id", UUID.randomUUID().toString());
                return body;
              }
              return StorageExamples.intermediate();
            })
        .when(objects)
        .read(any(), anyString());
    var running = query.find(owner, project, analysis).orElseThrow();
    assertThat(running.get("status").stringValue()).isEqualTo("RUNNING");
    assertThat(query.find(UUID.randomUUID(), project, analysis)).isEmpty();
    if (input.has("cancelled")) {
      db.sql("UPDATE analysis SET status='CANCELLED' WHERE analysis_id=?").param(analysis).update();
      return Map.of(
          "accepted",
          results.receive(event) == InitialAnalysisResults.Outcome.ACCEPTED,
          "sampleChanged",
          !query.find(owner, project, analysis).orElseThrow().get("sources").isEmpty());
    }
    if (input.has("sampleAttemptMatches")) {
      assertThatThrownBy(() -> results.receive(event)).isInstanceOf(IllegalArgumentException.class);
      var view = query.find(owner, project, analysis).orElseThrow();
      return Map.of(
          "adopted",
          db.sql("SELECT accepted_event_id IS NOT NULL FROM job WHERE job_id=?")
              .param(JOB)
              .query(Boolean.class)
              .single(),
          "canApprove",
          "PASSED".equals(view.get("validation_status").stringValue()));
    }
    assertThat(results.receive(event)).isEqualTo(InitialAnalysisResults.Outcome.ACCEPTED);
    int before = reads.get();
    assertThat(results.receive(event)).isEqualTo(InitialAnalysisResults.Outcome.DUPLICATE);
    assertThat(reads.get()).isEqualTo(before);
    var view = query.find(owner, project, analysis).orElseThrow();
    assertThat(view.toString())
        .doesNotContain("sample_ref", "intermediate_ref", "failure_raw_ref", "capstone-artifacts");
    if (ok == 0)
      return Map.of(
          "canApprove",
          "PASSED".equals(view.get("validation_status").stringValue()),
          "collections",
          db.sql("SELECT count(*) FROM job WHERE project_id=? AND job_type='COLLECTION'")
              .param(project)
              .query(Integer.class)
              .single());
    assertThat(view.get("candidate").get("fields").get(0).get("display_order").intValue()).isZero();
    return Map.of(
        "sampleReads",
        reads.get() - before,
        "failedSources",
        view.get("sources")
            .valueStream()
            .filter(s -> s.get("status").stringValue().equals("FAILED"))
            .count(),
        "canEdit",
        "READY".equals(view.get("status").stringValue()) && view.get("candidate").isObject());
  }
}
