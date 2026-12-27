package com.weavo.control.collection;

import static org.assertj.core.api.Assertions.assertThat;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.control.collection.application.InitialEndResults;
import com.weavo.testing.Messages;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 승인된 변경의 수집 실패부터 복구·적재·공개까지 실제 작업과 Outbox로 확인한다. */
public record ChangeRepairProbe(
    InitialCollectionProbe initial,
    RevisionSwitchProbe switcher,
    RepairActivationProbe repairs,
    InitialEndResults ends) {

  public void initialRepair() {
    var command = firstCollection();
    var change = id(command, "parent_job_id");
    var source = id(command.get("payload"), "source_id");
    var resumed = repair(command, false);
    var append = switcher.revision().collect(resumed, false);
    assertThat(append.path("payload").path("mode").asString()).isEqualTo("APPEND");
    assertThat(state(source)).isEqualTo("COLLECTING");
    assertThat(operations(change, "END_CHANGE")).isEmpty();
    var done = RevisionProbe.completion(append, 5);
    ((ObjectNode) done.get("payload")).put("dataset_revision", 18);
    var appendResults = repairs.verified().requests().appends();
    assertThat(appendResults.receive(done)).isEqualTo(Outcome.ACCEPTED);
    assertThat(appendResults.receive(done)).isEqualTo(Outcome.DUPLICATE);
    assertThat(state(source)).isEqualTo("RESOLVED");
    var link = id(target(command), "project_source_id");
    assertActive(link, 1, 3, ".repaired-title");
    var end = only(operations(change, "END_CHANGE"));
    assertThat(end.path("payload").path("disposition").asString()).isEqualTo("COMPLETED");
    var closed = Messages.resultFor(end, "dataset-end-result");
    var result = (ObjectNode) closed.get("payload");
    result
        .put("change_job_id", change.toString())
        .put("disposition", "COMPLETED")
        .put("dataset_revision", 18);
    result
        .putArray("committed_appends")
        .addObject()
        .put("project_source_id", link.toString())
        .set("job_id", append.get("job_id"));
    assertThat(ends.receive(closed)).isEqualTo(Outcome.ACCEPTED);
    assertThat(ends.receive(closed)).isEqualTo(Outcome.DUPLICATE);
    assertThat(
            db().sql("SELECT status FROM job WHERE job_id=?")
                .param(change)
                .query(String.class)
                .single())
        .isEqualTo("SUCCEEDED");
  }

  public void revisionRepair(boolean failureDuringPrepare) {
    var revision = switcher.revision();
    var runs = revision.startCollections();
    var first = runs.getFirst();
    var second = runs.getLast();
    var change = id(first, "parent_job_id");
    var project = id(target(first), "project_id");
    var source = id(second.get("payload"), "source_id");
    var prepared = revision.collect(first, false);
    revision.accept(RevisionProbe.completion(prepared, 5));
    var resumed = repair(second, failureDuringPrepare);
    assertThat(revision.activeV1(project)).isTrue();
    var recovered = revision.collect(resumed, false);
    assertThat(state(source)).isEqualTo("COLLECTING");
    assertThat(switcher.replacement().dispatch(change)).isFalse();
    revision.accept(RevisionProbe.completion(recovered, 5));
    assertThat(state(source)).isEqualTo("RESOLVED");
    assertThat(switcher.replacement().dispatch(change)).isTrue();
    assertThat(switcher.replacement().dispatch(change)).isFalse();
    var replace = only(operations(change, "REPLACE"));
    var request = replace.get("payload");
    assertThat(
            request
                .get("prepared_results")
                .valueStream()
                .map(row -> id(row, "prepared_job_id"))
                .toList())
        .containsExactlyInAnyOrder(id(prepared, "job_id"), id(recovered, "job_id"));
    var repaired = id(target(second), "project_source_id");
    assertThat(request.get("connector_revisions").size()).isEqualTo(2);
    for (var row : request.get("connector_revisions")) {
      assertThat(row.get("connector_revision").asInt())
          .isEqualTo(id(row, "project_source_id").equals(repaired) ? 4 : 3);
    }
    assertThat(revision.activeV1(project)).isTrue();
    var event = Messages.resultFor(replace, "dataset.applied");
    var result = (ObjectNode) event.get("payload");
    result
        .put("operation", "REPLACE")
        .put("project_id", project.toString())
        .put("change_job_id", change.toString())
        .put("dataset_revision", 21)
        .set("active_project_source_ids", request.get("final_project_source_ids"));
    assertThat(switcher.results().receive(event)).isEqualTo(Outcome.ACCEPTED);
    assertThat(switcher.results().receive(event)).isEqualTo(Outcome.DUPLICATE);
    switcher.close(change, switcher.completed(change));
    assertActive(repaired, 2, 4, ".repaired-title");
    assertActive(id(target(first), "project_source_id"), 2, 3, ".approved-title");
  }

  public void rejectedSync() {
    var command = firstCollection();
    var change = id(command, "parent_job_id");
    var source = id(command.get("payload"), "source_id");
    var event = requestSync(command, false);
    var response = (ObjectNode) event.get("payload");
    response
        .put("status", "FAILED")
        .putNull("connector_revision")
        .putObject("error")
        .put("code", "REVISION_CONFLICT")
        .put("message", "준비 버전 불일치")
        .put("retryable", false)
        .putObject("details");
    assertThat(repairs.sync().receive(event)).isEqualTo(Outcome.ACCEPTED);
    assertThat(repairs.sync().receive(event)).isEqualTo(Outcome.DUPLICATE);
    assertThat(state(source)).isEqualTo("NEEDS_REVIEW");
    assertThat(repairs.activation().dispatch(source)).isTrue();
    assertThat(repairs.activation().dispatch(source)).isFalse();
    assertThat(switcher.revision().manual().collections(source)).isOne();
    assertThat(
            db().sql(
                    "SELECT status FROM project_source WHERE project_source_id=? AND connector_revision=2")
                .param(id(target(command), "project_source_id"))
                .query(String.class)
                .single())
        .isEqualTo("NEEDS_REVIEW");
    assertThat(
            only(operations(change, "END_CHANGE")).path("payload").path("disposition").asString())
        .isEqualTo("ABANDONED");
  }

  private ObjectNode firstCollection() {
    var link = initial.startConnection();
    var change =
        db().sql("SELECT request_job_id FROM job_execution_link WHERE project_source_id=?")
            .param(link)
            .query(UUID.class)
            .single();
    return only(switcher.revision().commands(change, "collection.execute"));
  }

  private ObjectNode repair(ObjectNode command, boolean failureDuringPrepare) {
    var source = id(command.get("payload"), "source_id");
    var change = id(command, "parent_job_id");
    var event = requestSync(command, failureDuringPrepare);
    assertThat(repairs.sync().receive(event)).isEqualTo(Outcome.ACCEPTED);
    assertThat(repairs.sync().receive(event)).isEqualTo(Outcome.DUPLICATE);
    assertThat(state(source)).isEqualTo("SYNCED");
    var revision = switcher.revision();
    assertThat(revision.manual().collections(source)).isOne();
    assertThat(repairs.activation().dispatch(source)).isTrue();
    assertThat(repairs.activation().dispatch(source)).isFalse();
    assertThat(state(source)).isEqualTo("COLLECTING");
    assertThat(revision.manual().collections(source)).isEqualTo(2);
    var resumed =
        only(
            revision.commands(change, "collection.execute").stream()
                .filter(c ->
                    id(c.get("payload"), "source_id").equals(source)
                        && !c.get("job_id").equals(command.get("job_id")))
                .toList());
    assertThat(resumed.get("payload").get("execution_reason"))
        .isEqualTo(command.get("payload").get("execution_reason"));
    var next = target(resumed);
    for (var key : List.of("project_id", "project_source_id", "schema_version", "schema"))
      assertThat(next.get(key)).isEqualTo(target(command).get(key));
    assertThat(next.get("collection_mode").asString()).isEqualTo("FULL");
    assertThat(next.get("latest_records").isEmpty()).isTrue();
    assertThat(next.get("connector_revision").asInt())
        .isEqualTo(target(command).get("connector_revision").asInt() + 1);
    assertThat(next.get("field_connectors").get(0).get("selector").asString())
        .isEqualTo(".repaired-title");
    assertThat(operations(change, "END_CHANGE")).isEmpty();
    return resumed;
  }

  private ObjectNode requestSync(ObjectNode command, boolean failureDuringPrepare) {
    var change = id(command, "parent_job_id");
    var source = id(command.get("payload"), "source_id");
    var revision = switcher.revision();
    if (failureDuringPrepare) {
      var prepare = revision.collect(command, false);
      var failed = RevisionProbe.completion(prepare, -1);
      var error = ((ObjectNode) failed.get("payload")).putObject("error");
      error
          .put("code", "FIELD_EXTRACTION_FAILED")
          .put("stage", "FINAL_EXTRACTION")
          .put("message", "필드 추출 실패")
          .put("retryable", false)
          .putObject("details")
          .set("field_id", target(command).get("field_connectors").get(0).get("field_id"));
      revision.accept(failed);
    } else {
      failCollection(command);
    }
    assertThat(operations(change, "END_CHANGE")).isEmpty();
    var requests = repairs.verified().requests().repairs();
    assertThat(requests.dispatch(source)).isTrue();
    assertThat(requests.dispatch(source)).isFalse();
    var analysis =
        db().sql(
                """
                SELECT o.payload FROM source_repair r JOIN outbox o ON o.job_id=r.analysis_job_id
                WHERE r.change_job_id=? AND r.source_id=? AND o.message_type='analysis.execute'
                """)
            .params(change, source)
            .query((r, n) -> (ObjectNode) revision.fixture().json().readTree(r.getString(1)))
            .single();
    verifyRepair(analysis, target(command));
    assertThat(state(source)).isEqualTo("VERIFIED");
    assertThat(repairs.activation().dispatch(source)).isTrue();
    var sync = only(revision.commands(id(analysis, "job_id"), "dataset.apply"));
    var request = sync.get("payload");
    assertThat(request.get("operation").asString()).isEqualTo("SET_CONNECTOR_REVISION");
    assertThat(request.get("guard_scope").asString()).isEqualTo("CHANGE");
    assertThat(id(request, "change_job_id")).isEqualTo(change);
    for (var key : List.of("project_id", "project_source_id", "schema_version"))
      assertThat(request.get(key)).isEqualTo(target(command).get(key));
    int current = target(command).get("connector_revision").asInt();
    assertThat(request.get("expected_connector_revision").asInt()).isEqualTo(current);
    assertThat(request.get("connector_revision").asInt()).isEqualTo(current + 1);
    var event = Messages.resultFor(sync, "dataset-set-connector-active-result");
    var result = (ObjectNode) event.get("payload");
    for (var key :
        List.of(
            "project_id",
            "project_source_id",
            "guard_scope",
            "change_job_id",
            "schema_version",
            "connector_revision")) result.set(key, request.get(key));
    var stale = event.deepCopy().put("event_id", UUID.randomUUID().toString());
    var invalid = (ObjectNode) stale.get("payload");
    invalid.put("connector_revision", current);
    assertThat(repairs.sync().receive(stale)).isEqualTo(Outcome.STALE);
    invalid
        .put("connector_revision", current + 1)
        .put("change_job_id", UUID.randomUUID().toString());
    assertThat(repairs.sync().receive(stale)).isEqualTo(Outcome.STALE);
    invalid.put("guard_scope", "ACTIVE").putNull("change_job_id");
    assertThat(repairs.sync().receive(stale)).isEqualTo(Outcome.STALE);
    assertThat(state(source)).isEqualTo("SYNCING");
    assertThat(repairs.activation().dispatch(source)).isFalse();
    assertThat(revision.manual().collections(source)).isOne();
    assertThat(
            db().sql("SELECT count(*) FROM pending_connector WHERE change_job_id=?")
                .param(change)
                .query(Integer.class)
                .single())
        .isZero();
    return event;
  }

  private void verifyRepair(ObjectNode command, JsonNode target) {
    var verified = repairs.verified();
    var job = id(command, "job_id");
    var attempt = UUID.randomUUID();
    var request = command.get("payload");
    assertThat(request.get("purpose").asString()).isEqualTo("REPAIR_CONNECTOR");
    assertThat(request.get("recovery_baselines").size()).isOne();
    var baseline = request.get("recovery_baselines").get(0);
    assertThat(baseline.get("latest_records").isEmpty()).isTrue();
    assertThat(baseline.hasNonNull("approved_sample_ref")).isTrue();
    for (var key :
        List.of("project_source_id", "schema_version", "connector_revision", "field_connectors"))
      assertThat(baseline.get(key)).isEqualTo(target.get(key));
    assertThat(switcher.revision().fixture().leases().claim("ANALYSIS", job, attempt).status())
        .isEqualTo("ACQUIRED");
    var event = Messages.resultFor(command, "analysis.completed");
    var payload = (ObjectNode) event.get("payload");
    for (var key : List.of("analysis_id", "project_id", "revision", "purpose"))
      payload.set(key, request.get(key));
    payload
        .put("attempt_id", attempt.toString())
        .put("schema_change_required", false)
        .putNull("recommendation_sample_count");
    var candidate = request.get("current_candidate").deepCopy();
    ((ObjectNode) candidate.get("source_configs").get(0).get("field_connectors").get(0))
        .put("selector", ".repaired-title");
    payload.set("candidate", candidate);
    verified.sample(
        payload.putArray("source_results").addObject(),
        baseline,
        job,
        attempt,
        id(payload, "analysis_id"),
        false,
        1);
    assertThat(verified.results().receive(event)).isEqualTo(Outcome.ACCEPTED);
    assertThat(verified.results().receive(event)).isEqualTo(Outcome.DUPLICATE);
  }

  private void failCollection(ObjectNode command) {
    var fixture = switcher.revision().fixture();
    var event = fixture.completed(command, fixture.json().createObjectNode());
    var result = (ObjectNode) event.get("payload");
    for (var key : List.of("source_id", "navigation_revision"))
      result.set(key, command.get("payload").get(key));
    result.put("status", "FAILED").put("stop_reason", "END_OF_LIST").putNull("snapshot_ref");
    var row = (ObjectNode) result.get("project_results").get(0);
    for (var key :
        List.of("project_id", "project_source_id", "schema_version", "connector_revision"))
      row.set(key, target(command).get(key));
    var error =
        row.put("status", "FAILED")
            .put("can_ingest", false)
            .putNull("normal_extracted_record_count")
            .putObject("error")
            .put("code", "FIELD_EXTRACTION_FAILED")
            .put("stage", "CRAWLER_EXTRACTION")
            .put("message", "선택자 불일치")
            .put("retryable", false);
    error
        .putObject("details")
        .set("field_id", target(command).get("field_connectors").get(0).get("field_id"));
    result.set("error", error);
    assertThat(
            fixture
                .leases()
                .claim("COLLECTION", id(command, "job_id"), id(result, "attempt_id"))
                .status())
        .isEqualTo("ACQUIRED");
    assertThat(fixture.results().receive(event)).isEqualTo(Outcome.ACCEPTED);
    assertThat(fixture.results().receive(event)).isEqualTo(Outcome.DUPLICATE);
    assertThat(switcher.revision().commands(id(command, "job_id"), "ingestion.execute")).isEmpty();
  }

  private void assertActive(UUID link, int version, int revision, String selector) {
    assertThat(
            db().sql(
                    """
                    SELECT c.selector FROM project_source s JOIN field_connector c USING(project_source_id)
                    WHERE s.project_source_id=? AND s.status='ACTIVE' AND s.connector_revision=?
                      AND c.connector_revision=s.connector_revision AND c.schema_version=?
                    """)
                .params(link, revision, version)
                .query(String.class)
                .single())
        .isEqualTo(selector);
  }

  private List<ObjectNode> operations(UUID change, String operation) {
    return switcher.revision().commands(change, "dataset.apply").stream()
        .filter(c -> operation.equals(c.path("payload").path("operation").asString()))
        .toList();
  }

  private String state(UUID source) {
    return db().sql(
            "SELECT status FROM source_repair WHERE source_id=? AND change_job_id IS NOT NULL")
        .param(source)
        .query(String.class)
        .single();
  }

  private JdbcClient db() {
    return initial.db();
  }

  private static JsonNode target(ObjectNode command) {
    return command.get("payload").get("projects").get(0);
  }

  private static ObjectNode only(List<ObjectNode> commands) {
    assertThat(commands).hasSize(1);
    return commands.getFirst();
  }

  private static UUID id(JsonNode row, String key) {
    return UUID.fromString(row.get(key).asString());
  }
}
