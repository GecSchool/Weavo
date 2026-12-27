package com.weavo.control.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.control.analysis.infrastructure.AnalysisObjects;
import com.weavo.control.collection.application.AppendResults;
import com.weavo.control.collection.application.InitialChangeResults;
import com.weavo.control.collection.application.InitialEndResults;
import com.weavo.control.collection.application.RecheckResults;
import com.weavo.control.collection.infrastructure.CollectionInputs;
import com.weavo.testing.Messages;
import com.weavo.testing.StorageExamples;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 종료한 최초 변경의 0건 연결만 다시 검증해 공개 여부에 맞는 새 변경을 끝까지 진행한다. */
public record RecheckResultProbe(
    CollectionResultProbe fixture,
    MockMvc mvc,
    InitialEndResults ends,
    RecheckResults rechecks,
    AnalysisObjects objects,
    CollectionInputs inputs,
    InitialChangeResults changes,
    AppendResults appends) {

  public Object observe(UUID owner, JsonNode input) {
    return fixture
        .transactions()
        .execute(tx -> {
          tx.setRollbackOnly();
          return exercise(owner, input.get("published").booleanValue(), Case.SUCCESS);
        });
  }

  private enum Case {
    SUCCESS,
    FAILED_VALIDATION,
    BEGIN_REJECTED,
    EMPTY_AGAIN
  }

  public void verifyFailures(UUID owner) {
    for (var scenario : List.of(Case.FAILED_VALIDATION, Case.BEGIN_REJECTED, Case.EMPTY_AGAIN)) {
      fixture
          .transactions()
          .executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            exercise(owner, scenario == Case.EMPTY_AGAIN, scenario);
          });
    }
  }

  private Object exercise(UUID owner, boolean published, Case scenario) {
    var api = new RecheckProbe(fixture, mvc, ends);
    var previous = UUID.randomUUID();
    var input = fixture.json().createObjectNode();
    if (published) input.putArray("canIngest").add(false).add(true);
    var first = fixture.enqueue(input, previous);
    var target = first.path("payload").get("projects").get(0);
    var project = id(target, "project_id");
    var link = id(target, "project_source_id");
    fixture
        .db()
        .sql("UPDATE project SET owner_id=? WHERE project_id=?")
        .params(owner, project)
        .update();
    if (published) {
      // 최초 수집에서 두 번째 연결은 공개하고 첫 번째 연결에만 추출 0건 문제가 남는다.
      var append = collect(first, input, true);
      close(api.endResult(previous, project, "ABANDONED"), append);
    } else {
      api.completeEmpty(first);
      assertThat(ends.receive(api.endResult(previous, project, "ABANDONED")))
          .isEqualTo(Outcome.ACCEPTED);
    }
    assertThat(
            fixture
                .db()
                .sql(
                    """
                    SELECT p.status FROM project p JOIN project_source s USING(project_id)
                    JOIN approved_change a ON a.project_id=p.project_id
                    JOIN source_issue i ON i.project_source_id=s.project_source_id
                    WHERE a.change_job_id=? AND a.end_confirmed_at IS NOT NULL AND p.current_job_id IS NULL
                      AND s.project_source_id=? AND s.status='NEEDS_REVIEW' AND i.resolved_at IS NULL
                      AND i.recheck_allowed
                    """)
                .params(previous, link)
                .query(String.class)
                .single())
        .isEqualTo(published ? "ACTIVE" : "NEEDS_REVIEW");

    var request = api.request(project, link);
    var command = analysisCommand(request.jobId(), request.analysisId());
    if (scenario == Case.FAILED_VALIDATION) {
      var event = Messages.resultFor(command, "analysis.completed");
      var attempt = UUID.randomUUID();
      var payload = (ObjectNode) event.get("payload");
      payload
          .put("analysis_id", request.analysisId().toString())
          .put("attempt_id", attempt.toString())
          .put("purpose", "RECHECK_SOURCE")
          .put("status", "FAILED")
          .putNull("recommendation_sample_count")
          .putNull("candidate")
          .putArray("source_results");
      payload
          .putObject("error")
          .put("code", "EMPTY_LIST")
          .put("message", "빈 목록")
          .putObject("details");
      assertThat(fixture.leases().claim("ANALYSIS", request.jobId(), attempt).status())
          .isEqualTo("ACQUIRED");
      assertThat(rechecks.receive(event)).isEqualTo(Outcome.ACCEPTED);
      assertThat(rechecks.receive(event)).isEqualTo(Outcome.DUPLICATE);
      assertThat(
              fixture
                  .db()
                  .sql("SELECT status FROM job WHERE job_id=?")
                  .param(request.jobId())
                  .query(String.class)
                  .single())
          .isEqualTo("FAILED");
      assertNoPendingChange(project, link, false);
      return null;
    }
    analyze(command, project, link, published);
    assertThat(api.request(project, link)).isEqualTo(request);
    assertThat(
            new com.weavo.control.project.infrastructure.ProjectSourceQuery(fixture.db())
                .forProject(project).stream().anyMatch(s -> request.equals(s.currentRecheck())))
        .isTrue();

    var change =
        fixture
            .db()
            .sql(
                """
                SELECT a.change_job_id FROM approved_change a JOIN project p USING(project_id)
                WHERE p.project_id=? AND a.change_job_id=p.current_job_id AND a.end_confirmed_at IS NULL
                """)
            .param(project)
            .query(UUID.class)
            .single();
    assertThat(change).isNotEqualTo(previous);
    var begin = command(change, "dataset.apply");
    var payload = begin.get("payload");
    assertThat(id(payload, "change_job_id")).isEqualTo(change);
    var operation = payload.get("operation").stringValue();
    var type = payload.get("change_type").stringValue();
    assertThat(operation).isEqualTo("BEGIN_CHANGE");
    assertThat(type).isEqualTo(published ? "SOURCE_CHANGE" : "INITIAL");
    assertThat(payload.get("target_schema_version").intValue()).isOne();
    if (published) {
      assertThat(payload.get("expected_schema_version").intValue()).isOne();
      assertThat(payload.get("add_project_source_ids").size()).isOne();
      assertThat(payload.get("add_project_source_ids").get(0).stringValue())
          .isEqualTo(link.toString());
    } else assertThat(payload.get("expected_schema_version").isNull()).isTrue();
    assertThat(payload.get("target_project_source_ids").size()).isOne();
    assertThat(payload.get("target_project_source_ids").get(0).stringValue())
        .isEqualTo(link.toString());
    assertThat(payload.get("target_connector_revisions").size()).isOne();
    assertThat(id(payload.get("target_connector_revisions").get(0), "project_source_id"))
        .isEqualTo(link);
    if (scenario == Case.BEGIN_REJECTED) {
      var rejected = Messages.resultFor(begin, "dataset-end-result");
      var reply = (ObjectNode) rejected.get("payload");
      reply
          .put("change_job_id", change.toString())
          .put("operation", "BEGIN_CHANGE")
          .put("status", "FAILED")
          .putNull("disposition")
          .putNull("dataset_revision")
          .putNull("change_state")
          .putArray("committed_appends");
      var error = reply.putObject("error").put("code", "CHANGE_PENDING").put("message", "이미 열린 변경");
      error.putObject("details");
      assertThat(changes.receive(rejected)).isEqualTo(Outcome.STALE);
      rejected.put("event_id", UUID.randomUUID().toString());
      error.put("code", "INVALID_CHANGE");
      assertThat(changes.receive(rejected)).isEqualTo(Outcome.ACCEPTED);
      assertThat(changes.receive(rejected)).isEqualTo(Outcome.DUPLICATE);
      assertThat(commands(change, "collection.execute")).isEmpty();
      assertNoPendingChange(project, link, false);
      return null;
    }
    open(begin, change, published);
    var collection = command(change, "collection.execute");
    var projects = collection.get("payload").get("projects");
    assertThat(projects.size()).isOne();
    assertThat(id(projects.get(0), "project_source_id")).isEqualTo(link);
    assertThat(projects.get(0).get("collection_mode").stringValue()).isEqualTo("FULL");
    if (scenario == Case.EMPTY_AGAIN) {
      api.completeEmpty(collection);
      var end = api.endResult(change, project, "ABANDONED");
      assertThat(ends.receive(end)).isEqualTo(Outcome.STALE);
      ((ObjectNode) end.get("payload")).put("dataset_revision", 17);
      end.put("event_id", UUID.randomUUID().toString());
      assertThat(ends.receive(end)).isEqualTo(Outcome.ACCEPTED);
      assertThat(commands(id(collection, "job_id"), "ingestion.execute")).isEmpty();
      assertNoPendingChange(project, link, true);
      return null;
    }
    var appended = collect(collection, fixture.json().createObjectNode(), false);
    assertThat(appended.get("payload").get("mode").stringValue())
        .isEqualTo(published ? "APPROVED_SOURCE_APPEND" : "APPEND");
    close(api.endResult(change, project, "COMPLETED"), appended);
    assertThat(
            fixture
                .db()
                .sql(
                    """
                    SELECT count(*) FROM project p JOIN project_source s USING(project_id)
                    JOIN approved_change a ON p.project_id=a.project_id
                    WHERE a.change_job_id=? AND a.end_confirmed_at IS NOT NULL AND p.status='ACTIVE'
                      AND p.current_job_id IS NULL AND s.status='ACTIVE'
                    """)
                .param(change)
                .query(Integer.class)
                .single())
        .isEqualTo(published ? 2 : 1);
    assertThat(
            fixture
                .db()
                .sql(
                    "SELECT count(*) FROM source_issue WHERE project_source_id=? AND resolved_at IS NULL")
                .param(link)
                .query(Integer.class)
                .single())
        .isZero();

    return published
        ? Map.of("newChange", !change.equals(previous), "type", type)
        : Map.of("newChange", !change.equals(previous), "type", type, "operation", operation);
  }

  private void assertNoPendingChange(UUID project, UUID link, boolean published) {
    assertThat(
            fixture
                .db()
                .sql(
                    """
                    SELECT p.status FROM project p JOIN project_source s USING(project_id)
                    WHERE p.project_id=? AND s.project_source_id=? AND s.status='NEEDS_REVIEW' AND p.current_job_id IS NULL
                      AND NOT EXISTS(SELECT 1 FROM approved_change a WHERE a.project_id=p.project_id AND a.end_confirmed_at IS NULL)
                      AND EXISTS(SELECT 1 FROM source_issue i WHERE i.project_source_id=s.project_source_id AND i.resolved_at IS NULL)
                    """)
                .params(project, link)
                .query(String.class)
                .single())
        .isEqualTo(published ? "ACTIVE" : "NEEDS_REVIEW");
    if (published)
      assertThat(
              fixture
                  .db()
                  .sql("SELECT count(*) FROM project_source WHERE project_id=? AND status='ACTIVE'")
                  .param(project)
                  .query(Integer.class)
                  .single())
          .isOne();
  }

  ObjectNode analysisCommand(UUID job, UUID analysis) {
    var command =
        fixture
            .db()
            .sql(
                """
                SELECT payload::text FROM outbox
                WHERE job_id=? AND message_type='analysis.execute' AND worker_queue='analysis'
                """)
            .param(job)
            .query((r, n) -> (ObjectNode) fixture.json().readTree(r.getString(1)))
            .single();
    assertThat(id(command.get("payload"), "analysis_id")).isEqualTo(analysis);
    return command;
  }

  void analyze(ObjectNode command, UUID project, UUID link, boolean published) {
    var event = Messages.resultFor(command, "analysis.completed");
    var request = command.get("payload");
    var payload = (ObjectNode) event.get("payload");
    var analysis = id(request, "analysis_id");
    var job = id(command, "job_id");
    var attempt = UUID.randomUUID();
    payload
        .put("analysis_id", analysis.toString())
        .put("attempt_id", attempt.toString())
        .put("purpose", "RECHECK_SOURCE")
        .putNull("recommendation_sample_count");
    var candidate = request.get("current_candidate");
    payload.set("candidate", candidate);
    var result = (ObjectNode) payload.get("source_results").get(0);
    result.putNull("intermediate_ref");
    var key =
        "analysis/"
            + analysis
            + "/revisions/1/"
            + link
            + "/"
            + job
            + "/"
            + attempt
            + "/sample.json";
    var ref = (ObjectNode) result.get("sample_ref");
    ref.put("key", key).put("bucket", fixture.bucket());
    var body =
        StorageExamples.samples()
            .getFirst()
            .put("analysis_id", analysis.toString())
            .put("job_id", job.toString())
            .put("attempt_id", attempt.toString());
    doReturn(body).when(objects).read(ref, key);
    if (published) doReturn(true).when(inputs).matchesPublishedV1(project, candidate.get("schema"));
    assertThat(fixture.leases().claim("ANALYSIS", job, attempt).status()).isEqualTo("ACQUIRED");
    var old = event.deepCopy().put("event_id", UUID.randomUUID().toString());
    ((ObjectNode) old.get("payload")).put("attempt_id", UUID.randomUUID().toString());
    assertThat(rechecks.receive(old)).isEqualTo(Outcome.STALE);
    assertThat(rechecks.receive(event)).isEqualTo(Outcome.ACCEPTED);
    assertThat(rechecks.receive(event)).isEqualTo(Outcome.DUPLICATE);
    verify(objects).read(ref, key);
    if (published) verify(inputs).matchesPublishedV1(project, candidate.get("schema"));
  }

  private void open(ObjectNode begin, UUID change, boolean published) {
    var event = Messages.resultFor(begin, "dataset-end-result");
    ((ObjectNode) event.get("payload"))
        .put("change_job_id", change.toString())
        .put("operation", "BEGIN_CHANGE")
        .put("change_state", "OPEN")
        .putNull("disposition")
        .putNull("dataset_revision")
        .putArray("committed_appends");
    if (published) {
      assertThat(changes.receive(event)).isEqualTo(Outcome.STALE);
      assertThat(commands(change, "collection.execute")).isEmpty();
      ((ObjectNode) event.get("payload")).put("dataset_revision", 17);
      event.put("event_id", UUID.randomUUID().toString());
    }
    assertThat(changes.receive(event)).isEqualTo(Outcome.ACCEPTED);
    assertThat(changes.receive(event)).isEqualTo(Outcome.DUPLICATE);
    if (published) {
      assertThat(commands(change, "schema.prepare")).isEmpty();
    } else {
      assertThat(commands(change, "collection.execute")).isEmpty();
      var ready = Messages.resultFor(command(change, "schema.prepare"), "schema.prepared");
      ((ObjectNode) ready.get("payload")).put("change_job_id", change.toString());
      assertThat(changes.receive(ready)).isEqualTo(Outcome.ACCEPTED);
    }
  }

  ObjectNode collect(ObjectNode command, JsonNode input, boolean partial) {
    var event = fixture.completed(command, input);
    var payload = (ObjectNode) event.get("payload");
    var job = id(command, "job_id");
    assertThat(fixture.leases().claim("COLLECTION", job, id(payload, "attempt_id")).status())
        .isEqualTo("ACQUIRED");
    if (partial) {
      payload.put("status", "PARTIAL");
      var zero = (ObjectNode) payload.get("project_results").get(0);
      zero.put("status", "FAILED")
          .put("can_ingest", false)
          .put("normal_extracted_record_count", 0)
          .put("null_skipped_record_count", 2);
      zero.set(
          "error",
          Messages.example("collection-empty-extraction-null-skips").path("payload").get("error"));
    }
    assertThat(fixture.results().receive(event)).isEqualTo(Outcome.ACCEPTED);
    return append(job, partial ? 17 : 18);
  }

  ObjectNode append(UUID job, int revision) {
    var append = command(job, "ingestion.execute");
    var completed = Messages.resultFor(append, "ingestion.completed");
    var data = (ObjectNode) completed.get("payload");
    for (var field :
        List.of(
            "project_id",
            "project_source_id",
            "source_id",
            "schema_version",
            "connector_revision",
            "mode",
            "change_job_id")) data.set(field, append.get("payload").get(field));
    data.put("dataset_revision", revision);
    assertThat(appends.receive(completed)).isEqualTo(Outcome.ACCEPTED);
    assertThat(appends.receive(completed)).isEqualTo(Outcome.DUPLICATE);
    return completed;
  }

  void close(ObjectNode end, ObjectNode append) {
    var payload = (ObjectNode) end.get("payload");
    payload.set("dataset_revision", append.get("payload").get("dataset_revision"));
    var committed = payload.putArray("committed_appends").addObject();
    committed.set("project_source_id", append.get("payload").get("project_source_id"));
    committed.set("job_id", append.get("job_id"));
    assertThat(ends.receive(end)).isEqualTo(Outcome.ACCEPTED);
    assertThat(ends.receive(end)).isEqualTo(Outcome.DUPLICATE);
  }

  private ObjectNode command(UUID parent, String type) {
    var rows = commands(parent, type);
    assertThat(rows).hasSize(1);
    return rows.getFirst();
  }

  private List<ObjectNode> commands(UUID parent, String type) {
    return fixture
        .db()
        .sql(
            """
            SELECT o.payload::text FROM outbox o JOIN job j USING(job_id)
            WHERE j.parent_job_id=? AND o.message_type=?
            """)
        .params(parent, type)
        .query((r, n) -> (ObjectNode) fixture.json().readTree(r.getString(1)))
        .list();
  }

  private static UUID id(JsonNode node, String field) {
    return UUID.fromString(node.get(field).stringValue());
  }
}
