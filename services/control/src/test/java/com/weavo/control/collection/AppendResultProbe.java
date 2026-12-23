package com.weavo.control.collection;

import static org.assertj.core.api.Assertions.assertThat;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.control.collection.application.AppendResults;
import com.weavo.control.collection.application.CollectionSummary;
import com.weavo.control.collection.application.InitialEndResults;
import com.weavo.control.job.application.JobDetails;
import com.weavo.control.job.infrastructure.JobQuery;
import com.weavo.testing.Messages;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 실제 APPEND 작업과 출처별 공개 결과를 변경 종료 응답까지 대조한다. */
public record AppendResultProbe(
    JdbcClient db,
    ObjectMapper json,
    CollectionResultProbe collected,
    AppendResults appends,
    CollectionSummary summary,
    InitialEndResults ends,
    JobQuery history) {

  public Object observe(JsonNode input) {
    return collected
        .transactions()
        .execute(tx -> {
          tx.setRollbackOnly();
          if (input.has("children")) {
            var collection = collected.collect(null, input.get("children").size());
            var jobs = commands(collection, "ingestion.execute");
            append(jobs.getFirst(), true);
            var pending = id(jobs.getLast());
            assertThat(
                    db.sql(
                            """
                            UPDATE job SET status='RUNNING',started_at=clock_timestamp()
                            WHERE job_id=? AND status='QUEUED' AND accepted_event_id IS NULL
                            """)
                        .param(pending)
                        .update())
                .isEqualTo(1);
            boolean finishedDuringAppend = summary.finished(collection);
            append(jobs.getLast(), true);
            assertThat(summary.finished(collection)).isTrue();
            return Map.of("finished", finishedDuringAppend);
          }
          if ("ingestion.completed".equals(input.path("message").asString(""))) {
            var collection = collected.collect(null, 1);
            var command = commands(collection, "ingestion.execute").getFirst();
            append(command, true);
            assertThat(summary.finished(collection)).isTrue();
            return db.sql(
                    """
                    SELECT r.normal_extracted_record_count,j.ingestion_result->>'dataset_revision'
                    FROM job j JOIN job_project_result r USING(job_id) WHERE j.job_id=?
                    """)
                .param(id(command))
                .query((r, n) -> Map.of("normal", r.getLong(1), "datasetRevision", r.getLong(2)))
                .single();
          }
          return initial(input);
        });
  }

  public void verifyPendingRecovery() {
    collected
        .transactions()
        .executeWithoutResult(tx -> {
          tx.setRollbackOnly();
          var change = UUID.randomUUID();
          var collection = collected.collect(change, 1);
          var request = commands(collection, "ingestion.execute").getFirst();
          var event = Messages.resultFor(request, "ingestion-failed");
          ((ObjectNode) event.get("payload")).put("change_job_id", change.toString());
          assertThat(appends.receive(event)).isEqualTo(Outcome.ACCEPTED);
          assertThat(status(id(request))).isEqualTo("FAILED");
          assertThat(status(change)).isEqualTo("RUNNING");
          assertThat(confirmed(change)).isFalse();
          assertThat(commands(change, "dataset.apply")).isEmpty();
          verifyChange(change, "HELD", null);
        });
  }

  private void verifyChange(UUID change, String state, Integer version) {
    var project =
        db.sql("SELECT project_id FROM job WHERE job_id=?")
            .param(change)
            .query(UUID.class)
            .single();
    var visible = history.find(project, change).orElseThrow();
    assertThat(visible.changeResult())
        .isEqualTo(new JobDetails.Change("INITIAL", state, version, false));
    assertThat(visible.status()).isEqualTo(status(change));
  }

  private Object initial(JsonNode input) {
    var change = UUID.randomUUID();
    int successful = input.path("success").asInt(1);
    int failed = input.path("failed").asInt(0);
    var collection = collected.collect(change, successful + failed);
    verifyChange(change, "APPLYING", null);
    var jobs = commands(collection, "ingestion.execute");
    assertThat(jobs).hasSize(successful + failed);
    for (int i = 0; i < jobs.size(); i++) {
      assertThat(summary.finished(collection)).isFalse();
      assertThat(commands(change, "dataset.apply")).isEmpty();
      append(jobs.get(i), i < successful);
    }
    assertThat(summary.finished(collection)).isTrue();
    verifyChange(change, "APPLYING", successful == 0 ? null : 1);
    var end = commands(change, "dataset.apply");
    assertThat(end).hasSize(1);
    var request = end.getFirst();
    var payload = request.get("payload");
    assertThat(payload.get("operation").stringValue()).isEqualTo("END_CHANGE");
    assertThat(payload.get("change_job_id").stringValue()).isEqualTo(change.toString());
    assertThat(payload.get("disposition").stringValue())
        .isEqualTo(failed == 0 ? "COMPLETED" : "ABANDONED");
    assertThat(status(change)).isEqualTo("RUNNING");
    assertThat(confirmed(change)).isFalse();
    assertThat(links(collection, "ACTIVE")).isEqualTo(successful);
    assertThat(links(collection, "NEEDS_REVIEW")).isEqualTo(failed);

    var event = Messages.resultFor(request, "dataset-end-result");
    var data = (ObjectNode) event.get("payload");
    data.set("change_job_id", payload.get("change_job_id"));
    data.set("disposition", payload.get("disposition"));
    var committed = data.putArray("committed_appends");
    for (int i = 0; i < successful; i++) {
      var append = jobs.get(i);
      var item = committed.addObject();
      item.set("job_id", append.get("job_id"));
      item.set("project_source_id", append.get("payload").get("project_source_id"));
    }
    if (successful == 0) data.putNull("dataset_revision");
    else data.put("dataset_revision", 18);
    if (successful > 0) {
      var mismatch = event.deepCopy().put("event_id", UUID.randomUUID().toString());
      ((ObjectNode) mismatch.path("payload").get("committed_appends").get(0))
          .put("job_id", UUID.randomUUID().toString());
      assertThat(ends.receive(mismatch)).isEqualTo(Outcome.STALE);
      assertThat(confirmed(change)).isFalse();
      assertThat(status(change)).isEqualTo("RUNNING");
    }
    assertThat(ends.receive(event)).isEqualTo(Outcome.ACCEPTED);
    assertThat(ends.receive(event)).isEqualTo(Outcome.DUPLICATE);
    assertThat(confirmed(change)).isTrue();
    verifyChange(change, successful == 0 ? "FAILED" : "COMPLETED", successful == 0 ? null : 1);
    assertThat(status(id(request))).isEqualTo("SUCCEEDED");
    var stored = storedResult(event);
    assertThat(stored.get("committed_appends")).isEqualTo(committed);
    assertThat(commands(change, "dataset.apply")).hasSize(1);
    int active = links(collection, "ACTIVE");
    int review = links(collection, "NEEDS_REVIEW");
    var project =
        db.sql(
                """
                SELECT p.status FROM approved_change a JOIN project p USING(project_id)
                WHERE a.change_job_id=? AND p.current_job_id IS NULL
                """)
            .param(change)
            .query(String.class)
            .single();
    assertThat(project).isEqualTo(successful == 0 ? "NEEDS_REVIEW" : "ACTIVE");
    String state = status(change);
    if (failed == 0) {
      assertThat(state).isEqualTo("SUCCEEDED");
      return Map.of(
          "state",
          stored.get("change_state").stringValue(),
          "committedAppends",
          stored.get("committed_appends").size());
    }
    if (successful == 0) {
      assertThat(state).isEqualTo("FAILED");
      assertThat(review).isEqualTo(failed);
      return Map.of("publishedSources", active, "public", project.equals("ACTIVE"));
    }
    assertThat(state).isEqualTo("PARTIAL");
    return Map.of(
        "publishedSources",
        active,
        "failedSources",
        review,
        "completeSuccess",
        state.equals("SUCCEEDED"));
  }

  private void append(ObjectNode command, boolean successful) {
    var event =
        Messages.resultFor(command, successful ? "ingestion.completed" : "ingestion-failed");
    var payload = (ObjectNode) event.get("payload");
    var request = command.get("payload");
    for (String key :
        List.of(
            "project_id",
            "project_source_id",
            "source_id",
            "mode",
            "schema_version",
            "connector_revision",
            "change_job_id")) payload.set(key, request.get(key));
    if (!successful) {
      payload
          .putObject("error")
          .put("code", "ACCESS_BLOCKED")
          .put("stage", "SNAPSHOT_READ")
          .put("message", "접근 권한을 확인해야 합니다.")
          .put("retryable", false)
          .putObject("details");
    }
    var wrong = event.deepCopy().put("event_id", UUID.randomUUID().toString());
    ((ObjectNode) wrong.get("payload")).put("project_source_id", UUID.randomUUID().toString());
    assertThat(appends.receive(wrong)).isEqualTo(Outcome.STALE);
    assertThat(appends.receive(event)).isEqualTo(Outcome.ACCEPTED);
    assertThat(appends.receive(event)).isEqualTo(Outcome.DUPLICATE);
    assertThat(appends.receive(event.deepCopy().put("event_id", UUID.randomUUID().toString())))
        .isIn(Outcome.STALE, Outcome.DUPLICATE);
    assertThat(status(id(command))).isEqualTo(successful ? "SUCCEEDED" : "FAILED");
    assertThat(storedResult(event).get("project_source_id"))
        .isEqualTo(request.get("project_source_id"));
  }

  private JsonNode storedResult(ObjectNode event) {
    return json.readTree(
        db.sql(
                """
                SELECT j.ingestion_result::text FROM job j JOIN received_event r USING(job_id)
                WHERE j.job_id=? AND r.event_id=j.accepted_event_id AND r.event_id=?
                """)
            .params(id(event), UUID.fromString(event.get("event_id").stringValue()))
            .query(String.class)
            .single());
  }

  private List<ObjectNode> commands(UUID parent, String type) {
    return db.sql(
            """
            SELECT o.payload::text FROM outbox o JOIN job j USING(job_id)
            WHERE j.parent_job_id=? AND o.message_type=? AND o.worker_queue='ingestion'
            ORDER BY j.job_id
            """)
        .params(parent, type)
        .query((r, n) -> (ObjectNode) json.readTree(r.getString(1)))
        .list();
  }

  private int links(UUID collection, String status) {
    return db.sql(
            """
            SELECT count(*) FROM project_source s JOIN job_execution_link l USING(project_source_id)
            WHERE l.collection_job_id=? AND s.status=?
            """)
        .params(collection, status)
        .query(Integer.class)
        .single();
  }

  private String status(UUID job) {
    return db.sql("SELECT status FROM job WHERE job_id=?").param(job).query(String.class).single();
  }

  private boolean confirmed(UUID change) {
    return db.sql("SELECT end_confirmed_at IS NOT NULL FROM approved_change WHERE change_job_id=?")
        .param(change)
        .query(Boolean.class)
        .single();
  }

  private static UUID id(JsonNode command) {
    return UUID.fromString(command.get("job_id").stringValue());
  }
}
