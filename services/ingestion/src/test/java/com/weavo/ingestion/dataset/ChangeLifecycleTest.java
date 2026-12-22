package com.weavo.ingestion.dataset;

import static com.weavo.ingestion.dataset.ChangeFixture.payload;
import static com.weavo.ingestion.dataset.ChangeFixture.source;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import com.weavo.ingestion.job.CommandHandler;
import com.weavo.ingestion.job.ReceiptService;
import com.weavo.ingestion.job.ResultOutbox;
import com.weavo.ingestion.job.ResultQueue;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest
class ChangeLifecycleTest {
  @Autowired JdbcClient db;
  @Autowired CommandHandler handler;
  @Autowired ResultOutbox outbox;
  @MockitoBean ResultQueue queue;
  private ChangeFixture fixture;

  @BeforeEach
  void open() {
    fixture = new ChangeFixture(db);
  }

  @AfterEach
  void clean() {
    fixture.close();
  }

  @Test
  void startsTheFirstChangeOfANewProject() {
    var result = handle(fixture.initial());

    assertThat(result.path("status").stringValue()).isEqualTo("SUCCEEDED");
    assertThat(result.path("change_state").stringValue()).isEqualTo("OPEN");
    assertThat(result.path("replace_committed").booleanValue()).isFalse();
    assertThat(result.get("dataset_revision").isNull()).isTrue();
    assertThat(result.get("disposition").isNull()).isTrue();
    assertThat(result.get("error").isNull()).isTrue();
    assertThat(fixture.state()).isEqualTo("OPEN");
  }

  @Test
  void redeliveryRepublishesTheOriginalResult() {
    var begin = fixture.initial();
    handle(begin);
    var original = fixture.results(begin).getFirst();
    drain();
    assertThat(unpublished(begin)).isZero();

    // 키 순서만 다른 본문은 같은 요청이다.
    var reordered = begin.objectNode();
    begin.propertyNames().stream().sorted().forEach(name -> reordered.set(name, begin.get(name)));
    handler.handle(reordered.toString());

    assertThat(fixture.results(begin)).containsExactly(original);
    assertThat(unpublished(begin)).isOne();
  }

  @Test
  void aChangedBodyNeverReusesTheRecordedResult() {
    var begin = fixture.initial();
    handle(begin);
    drain();
    payload(begin).put("target_schema_version", 2);

    assertThatThrownBy(() -> handler.handle(begin.toString()))
        .isInstanceOf(ReceiptService.RequestChanged.class);
    assertThat(unpublished(begin)).isZero();
  }

  @Test
  void onlyOneOfTwoConcurrentChangesOpens() throws Exception {
    var first = fixture.initial();
    var second = fixture.initial();
    var other = UUID.randomUUID().toString();
    payload(second).put("change_job_id", other);
    second.put("parent_job_id", other);
    var barrier = new CyclicBarrier(2);
    try (var pool = Executors.newFixedThreadPool(2)) {
      Callable<String> a = () -> concurrent(barrier, first);
      Callable<String> b = () -> concurrent(barrier, second);
      var x = pool.submit(a);
      var y = pool.submit(b);
      assertThat(java.util.List.of(x.get(20, TimeUnit.SECONDS), y.get(20, TimeUnit.SECONDS)))
          .containsExactlyInAnyOrder("SUCCEEDED", "CHANGE_PENDING");
    }
  }

  @Test
  void aClosedChangeCannotBeReopened() {
    handle(fixture.initial());
    var end = handle(fixture.command("dataset-end-change"));
    assertThat(end.path("change_state").stringValue()).isEqualTo("CLOSED");
    assertThat(end.path("disposition").stringValue()).isEqualTo("ABANDONED");
    assertThat(end.path("committed_appends").size()).isZero();

    assertThat(error(handle(fixture.initial()))).isEqualTo("CHANGE_CLOSED");
    assertThat(error(handle(fixture.command("dataset-end-change")))).isEqualTo("CHANGE_CLOSED");
    var next = fixture.initial();
    payload(next).put("change_job_id", UUID.randomUUID().toString());
    assertThat(handle(next).path("status").stringValue()).isEqualTo("SUCCEEDED");
  }

  @Test
  void anAppliedReplacementCannotBeAbandoned() {
    fixture.publish(1);
    handle(fixture.command("dataset-begin-change"));
    var applied = fixture.receipt("REPLACE", "SUCCEEDED", null);

    var abandoned = handle(fixture.command("dataset-end-change"));
    assertThat(error(abandoned)).isEqualTo("ALREADY_APPLIED");
    assertThat(abandoned.path("error").path("details").path("applied_job_id").stringValue())
        .isEqualTo(applied.toString());
    assertThat(fixture.state()).isEqualTo("OPEN");

    var completed = fixture.command("dataset-end-change");
    payload(completed).put("disposition", "COMPLETED");
    var result = handle(completed);
    assertThat(result.path("replace_committed").booleanValue()).isTrue();
    assertThat(result.path("dataset_revision").longValue()).isEqualTo(20);
    assertThat(fixture.state()).isEqualTo("CLOSED");
  }

  @Test
  void endReportsOnlyCommittedWork() {
    fixture.publish(1);
    var begin = fixture.command("dataset-begin-change");
    handle(begin);
    var deleted = source(begin, "delete_project_source_ids");
    fixture.receipt("APPROVED_SOURCE_APPEND", "FAILED", source(begin, "add_project_source_ids"));
    var removal = fixture.receipt("UPDATE_SOURCES", "SUCCEEDED", null);

    var result = handle(fixture.command("dataset-end-change"));
    assertThat(result.path("committed_appends").size()).isZero();
    assertThat(result.path("committed_deletions").size()).isOne();
    var deletion = result.path("committed_deletions").get(0);
    assertThat(deletion.path("project_source_id").stringValue()).isEqualTo(deleted.toString());
    assertThat(deletion.path("job_id").stringValue()).isEqualTo(removal.toString());
  }

  @Test
  void rejectsStaleVersionsAndMismatchedTargets() {
    fixture.publish(2);
    assertThat(error(handle(fixture.command("dataset-begin-change"))))
        .isEqualTo("REVISION_CONFLICT");

    var missingRevision = fixture.command("dataset-begin-change");
    payload(missingRevision).put("expected_schema_version", 2).put("target_schema_version", 2);
    payload(missingRevision).putArray("target_connector_revisions");
    assertThat(error(handle(missingRevision))).isEqualTo("INVALID_CHANGE");

    var skipped = fixture.initial();
    payload(skipped)
        .put("change_type", "SCHEMA_REVISION")
        .put("expected_schema_version", 2)
        .put("target_schema_version", 4);
    ((ObjectNode) payload(skipped).get("target_connector_revisions").get(0))
        .put("schema_version", 4);
    assertThat(error(handle(skipped))).isEqualTo("INVALID_CHANGE");
    assertThat(fixture.state()).isEqualTo("NONE");
  }

  @Test
  void rejectsChangesToADeletedProjectOrSource() {
    fixture.publish(1);
    var begin = fixture.command("dataset-begin-change");
    db.sql(
            "INSERT INTO source_write_guard(project_id,project_source_id,deleted_at) VALUES (?,?,now())")
        .params(fixture.project, source(begin, "add_project_source_ids"))
        .update();
    assertThat(error(handle(begin))).isEqualTo("SOURCE_DELETED");

    db.sql("UPDATE project_data_state SET write_state='DELETED' WHERE project_id=?")
        .param(fixture.project)
        .update();
    assertThat(error(handle(fixture.command("dataset-begin-change")))).isEqualTo("PROJECT_DELETED");
  }

  @Test
  void anExpiredCommandIsConsumedWithoutChanges() {
    var begin = fixture.initial();
    begin.put("expires_at", Instant.now().minusSeconds(1).toString());
    handler.handle(begin.toString());
    assertThat(fixture.results(begin)).isEmpty();
    assertThat(fixture.state()).isEqualTo("NONE");
  }

  @Test
  void aFailedSendKeepsTheSameResultForRetry() {
    var begin = fixture.initial();
    handle(begin);
    drainOthers(begin);
    doThrow(new IllegalStateException("queue down")).when(queue).send(anyString());
    assertThatThrownBy(outbox::publishNext).isInstanceOf(IllegalStateException.class);
    assertThat(unpublished(begin)).isOne();

    doNothing().when(queue).send(anyString());
    drain();
    assertThat(unpublished(begin)).isZero();
    var event = fixture.results(begin).getFirst().path("event_id").stringValue();
    verify(queue, atLeastOnce()).send(contains(event));
  }

  private String concurrent(CyclicBarrier barrier, ObjectNode message) throws Exception {
    barrier.await(5, TimeUnit.SECONDS);
    var result = handle(message);
    return result.get("error").isNull() ? result.path("status").stringValue() : error(result);
  }

  private JsonNode handle(ObjectNode message) {
    handler.handle(message.toString());
    var results = fixture.results(message);
    assertThat(results).hasSize(1);
    assertThat(results.getFirst().path("event_type").stringValue()).isEqualTo("dataset.applied");
    return results.getFirst().get("payload");
  }

  private static String error(JsonNode result) {
    assertThat(result.path("status").stringValue()).isEqualTo("FAILED");
    return result.path("error").path("code").stringValue();
  }

  private void drain() {
    while (outbox.publishNext()) {}
  }

  private void drainOthers(ObjectNode message) {
    drain();
    db.sql("UPDATE result_outbox SET published_at=NULL WHERE job_id=?")
        .param(UUID.fromString(message.get("job_id").stringValue()))
        .update();
  }

  private int unpublished(ObjectNode message) {
    return db.sql("SELECT count(*) FROM result_outbox WHERE job_id=? AND published_at IS NULL")
        .param(UUID.fromString(message.get("job_id").stringValue()))
        .query(Integer.class)
        .single();
  }
}
