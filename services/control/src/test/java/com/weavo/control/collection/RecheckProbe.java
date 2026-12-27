package com.weavo.control.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.control.collection.application.InitialEndResults;
import com.weavo.control.project.application.ProjectDetails.Recheck;
import com.weavo.control.project.infrastructure.ProjectSourceQuery;
import com.weavo.testing.Messages;
import com.weavo.worker.infrastructure.messaging.AnalysisResultValidation;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 최초 수집 0건 후 재확인을 먼저 접수하고 기존 변경이 종료된 뒤 같은 작업을 발행한다. */
public record RecheckProbe(CollectionResultProbe fixture, MockMvc mvc, InitialEndResults ends) {
  public Object observe(UUID owner, JsonNode input) {
    fixture
        .transactions()
        .executeWithoutResult(tx -> {
          tx.setRollbackOnly();
          exercise(owner, input, true);
        });
    return fixture
        .transactions()
        .execute(tx -> {
          tx.setRollbackOnly();
          return exercise(owner, input, false);
        });
  }

  private Object exercise(UUID owner, JsonNode input, boolean resolved) {
    var db = fixture.db();
    var change = UUID.randomUUID();
    var command = fixture.enqueue(input, change);
    var target = command.path("payload").get("projects").get(0);
    var project = id(target, "project_id");
    var link = id(target, "project_source_id");
    db.sql("UPDATE project SET owner_id=? WHERE project_id=?").params(owner, project).update();
    completeEmpty(command);

    var requested = request(project, link);
    assertThat(request(project, link)).isEqualTo(requested);
    var sources = new ProjectSourceQuery(db);
    var pending = sources.forProject(project).getFirst().currentRecheck();
    assertThat(pending).isEqualTo(requested);
    var job = requested.jobId();
    var outbox = messages(job);
    assertThat(outbox).isEmpty();
    var queued =
        db.sql(
                """
                SELECT j.status='QUEUED' AND j.start_deadline IS NULL AND c.end_confirmed_at IS NULL
                FROM job j JOIN source_recheck r USING(job_id) JOIN approved_change c USING(change_job_id)
                WHERE j.job_id=? AND c.change_job_id=?
                """)
            .params(job, change)
            .query(Boolean.class)
            .single();
    assertThat(queued).isTrue();
    var waiting = Map.of("waiting", queued, "outbox", outbox);

    var end = endResult(change, project, "ABANDONED");
    var mismatch = end.deepCopy().put("event_id", UUID.randomUUID().toString());
    ((ObjectNode) mismatch.get("payload")).put("change_job_id", UUID.randomUUID().toString());
    assertThat(ends.receive(mismatch)).isEqualTo(Outcome.STALE);
    assertThat(messages(job)).isEmpty();
    if (resolved) {
      assertThat(
              db.sql(
                      """
                      UPDATE source_issue SET resolved_at=clock_timestamp()
                      WHERE project_source_id=? AND resolved_at IS NULL
                      """)
                  .param(link)
                  .update())
          .isOne();
    }
    assertThat(ends.receive(end)).isEqualTo(Outcome.ACCEPTED);
    assertThat(ends.receive(end)).isEqualTo(Outcome.DUPLICATE);
    if (resolved) {
      assertThat(messages(job)).isEmpty();
      assertThat(sources.forProject(project).getFirst().currentRecheck()).isNull();
      assertThat(
              db.sql("SELECT status FROM job WHERE job_id=? AND completed_at IS NOT NULL")
                  .param(job)
                  .query(String.class)
                  .single())
          .isEqualTo("CANCELLED");
      return waiting;
    }

    assertThat(messages(job)).containsExactly("analysis.execute");
    var sent =
        db.sql("SELECT payload::text FROM outbox WHERE job_id=? AND worker_queue='analysis'")
            .param(job)
            .query((r, n) -> fixture.json().readTree(r.getString(1)))
            .single();
    assertThat(id(sent, "job_id")).isEqualTo(job);
    var payload = sent.get("payload");
    assertThat(id(payload, "analysis_id")).isEqualTo(requested.analysisId());
    assertThat(id(payload, "project_id")).isEqualTo(project);
    assertThat(payload.get("purpose").stringValue()).isEqualTo("RECHECK_SOURCE");
    var source = id(command.get("payload"), "source_id");
    assertThat(payload.get("sources").size()).isOne();
    var item = payload.get("sources").get(0);
    assertThat(id(item, "source_id")).isEqualTo(source);
    assertThat(id(item, "project_source_id")).isEqualTo(link);
    var candidate = payload.get("current_candidate");
    AnalysisResultValidation.candidate(candidate, "$.payload.current_candidate");
    assertThat(candidate.get("source_configs").size()).isOne();
    assertThat(id(candidate.get("source_configs").get(0), "project_source_id")).isEqualTo(link);
    var failure = payload.get("failure_context");
    assertThat(id(failure, "source_job_id")).isEqualTo(id(command, "job_id"));
    assertThat(id(failure, "source_id")).isEqualTo(source);
    assertThat(failure.get("scope").stringValue()).isEqualTo("SOURCE");
    assertThat(failure.path("error").get("code").stringValue()).isEqualTo("EMPTY_LIST");
    return waiting;
  }

  Recheck request(UUID project, UUID link) {
    try {
      var response =
          mvc.perform(
                  post("/control/v1/projects/{p}/sources/{s}/recheck", project, link)
                      .header("Authorization", "Bearer recheck-flow"))
              .andExpect(status().isAccepted())
              .andReturn()
              .getResponse();
      var body = fixture.json().readTree(response.getContentAsByteArray());
      return new Recheck(id(body, "job_id"), id(body, "analysis_id"));
    } catch (Exception failure) {
      throw new AssertionError(failure);
    }
  }

  void completeEmpty(ObjectNode command) {
    var event = fixture.completed(command, fixture.json().createObjectNode());
    var payload = (ObjectNode) event.get("payload");
    assertThat(
            fixture
                .leases()
                .claim("COLLECTION", id(command, "job_id"), id(payload, "attempt_id"))
                .status())
        .isEqualTo("ACQUIRED");
    var error = Messages.example("collection-empty-list").path("payload").get("error");
    payload
        .put("status", "FAILED")
        .putNull("snapshot_ref")
        .put("stop_reason", "EMPTY_LIST")
        .put("list_item_count", 0);
    payload.set("error", error);
    var row = (ObjectNode) payload.get("project_results").get(0);
    row.put("status", "FAILED").put("can_ingest", false).putNull("normal_extracted_record_count");
    row.set("error", error);
    assertThat(fixture.results().receive(event)).isEqualTo(Outcome.ACCEPTED);
  }

  ObjectNode endResult(UUID change, UUID project, String disposition) {
    var command =
        fixture
            .db()
            .sql(
                """
                SELECT o.payload::text FROM outbox o JOIN job j USING(job_id)
                WHERE j.parent_job_id=? AND o.message_type='dataset.apply'
                  AND o.payload->'payload'->>'operation'='END_CHANGE'
                """)
            .param(change)
            .query((r, n) -> (ObjectNode) fixture.json().readTree(r.getString(1)))
            .single();
    assertThat(command.path("payload").get("disposition").stringValue()).isEqualTo(disposition);
    var event = Messages.resultFor(command, "dataset-end-result");
    ((ObjectNode) event.get("payload"))
        .put("project_id", project.toString())
        .put("change_job_id", change.toString())
        .put("disposition", disposition)
        .putNull("dataset_revision")
        .putArray("committed_appends");
    return event;
  }

  private List<String> messages(UUID job) {
    return fixture
        .db()
        .sql("SELECT message_type FROM outbox WHERE job_id=?")
        .param(job)
        .query(String.class)
        .list();
  }

  private static UUID id(JsonNode node, String name) {
    return UUID.fromString(node.get(name).stringValue());
  }
}
