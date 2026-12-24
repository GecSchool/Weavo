package com.weavo.control.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.control.collection.application.InitialChangeResults;
import com.weavo.control.collection.application.RevisionResults;
import com.weavo.control.collection.application.RevisionSwitch;
import com.weavo.control.job.infrastructure.JobQuery;
import com.weavo.control.job.infrastructure.OutboxPublisher;
import com.weavo.control.job.infrastructure.WorkerCommandSender;
import com.weavo.testing.Messages;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 같은 교체 결과의 재전달과 뒤늦은 포기 응답이 종료 작업을 중복 발행하지 않는지 확인한다. */
public record RevisionSwitchProbe(
    RevisionProbe revision,
    RevisionSwitch replacement,
    RevisionResults results,
    InitialChangeResults initial) {

  public Object observe(JsonNode input) {
    return revision
        .fixture()
        .transactions()
        .execute(tx -> {
          tx.setRollbackOnly();
          return exercise(input, revision.prepareAll());
        });
  }

  private Object exercise(JsonNode input, UUID change) {
    assertThat(replacement.dispatch(change)).isTrue();
    assertThat(replacement.dispatch(change)).isFalse();
    var commands = operations(change, "REPLACE");
    assertThat(commands).hasSize(1);
    var command = commands.getFirst();
    var request = command.get("payload");
    var project = id(request, "project_id");
    assertThat(id(request, "change_job_id")).isEqualTo(change);
    assertThat(request.get("expected_schema_version").intValue()).isOne();
    assertThat(request.get("target_schema_version").intValue()).isEqualTo(2);
    assertThat(request.get("final_project_source_ids").size()).isEqualTo(2);
    assertThat(request.get("delete_project_source_ids").isEmpty()).isTrue();
    assertThat(request.get("connector_revisions").size()).isEqualTo(2);
    for (var connector : request.get("connector_revisions"))
      assertThat(connector.get("connector_revision").intValue()).isEqualTo(3);
    var prepared =
        db().sql(
                """
                SELECT j.job_id FROM job j JOIN job c ON c.job_id=j.parent_job_id
                WHERE c.parent_job_id=? AND j.job_type='INGESTION' AND j.status='SUCCEEDED'
                  AND j.ingestion_result->>'mode'='PREPARE'
                """)
            .param(change)
            .query(UUID.class)
            .list();
    assertThat(prepared).hasSize(2);
    assertThat(
            request
                .get("prepared_results")
                .valueStream()
                .map(row -> id(row, "prepared_job_id"))
                .toList())
        .containsExactlyInAnyOrderElementsOf(prepared);
    assertThat(
            db().sql(
                    "SELECT apply_job_id FROM revision_preparation WHERE change_job_id=? AND status='REPLACING'")
                .param(change)
                .query(UUID.class)
                .single())
        .isEqualTo(id(command, "job_id"));
    assertThat(revision.activeV1(project)).isTrue();
    assertThat(operations(change, "END_CHANGE")).isEmpty();
    if (input.has("outcomeUnknown")) return resend(change, project, command);

    var event = Messages.resultFor(command, input.path("message").asString("dataset.applied"));
    var result = (ObjectNode) event.get("payload");
    result.set("project_id", request.get("project_id"));
    result.set("change_job_id", request.get("change_job_id"));
    result.set("active_project_source_ids", request.get("final_project_source_ids"));
    result.put("dataset_revision", 21);
    // 문서 예시는 operation을 생략하며 실제 Ingestion 응답은 이를 명시한다.
    if (!input.has("message")) result.put("operation", "REPLACE");
    var stale = event.deepCopy().put("event_id", UUID.randomUUID().toString());
    ((ObjectNode) stale.get("payload")).put("schema_version", 1);
    assertThat(results.receive(stale)).isEqualTo(Outcome.STALE);
    assertThat(revision.activeV1(project)).isTrue();
    assertThat(operations(change, "END_CHANGE")).isEmpty();

    assertThat(results.receive(event)).isEqualTo(Outcome.ACCEPTED);
    var end = completed(change);
    var version = activeVersion(project);
    assertThat(version).isEqualTo(2);
    var before = revision.commands(change, "dataset.apply").size();
    assertThat(results.receive(event)).isEqualTo(Outcome.DUPLICATE);
    if (input.has("alreadyApplied")) {
      var delayed = abandoned(change, command);
      before++;
      assertThat(results.receive(delayed)).isEqualTo(Outcome.ACCEPTED);
      assertThat(results.receive(delayed)).isEqualTo(Outcome.DUPLICATE);
      assertThat(
              db().sql("SELECT status FROM job WHERE job_id=?")
                  .param(id(delayed, "job_id"))
                  .query(String.class)
                  .single())
          .isEqualTo("FAILED");
      assertThat(results.receive(event)).isEqualTo(Outcome.DUPLICATE);
    }
    var duplicateFollowUps = revision.commands(change, "dataset.apply").size() - before;
    assertThat(duplicateFollowUps).isZero();
    assertThat(completed(change)).isEqualTo(end);
    close(change, end);
    assertThat(activeVersion(project)).isEqualTo(version);
    var history =
        new JobQuery(db(), revision.fixture().json())
            .find(project, change)
            .orElseThrow()
            .changeResult();
    assertThat(history.kind()).isEqualTo("SCHEMA_REVISION");
    assertThat(history.state()).isEqualTo("COMPLETED");
    assertThat(history.activeSchemaVersion()).isEqualTo(2);
    if (input.has("alreadyApplied"))
      return Map.of(
          "reconciledOnce", completedCount(change) == 1, "duplicateFollowUps", duplicateFollowUps);
    if (input.has("replaying")) return Map.of("duplicateFollowUps", duplicateFollowUps);
    return Map.of("active", version);
  }

  private Object resend(UUID change, UUID project, ObjectNode command) {
    var sender = mock(WorkerCommandSender.class);
    // 직접 생성해 트랜잭션을 공유하되 메시지는 대역에서 캡처한다.
    var publisher =
        new OutboxPublisher(
            db(),
            revision.fixture().transactions(),
            sender,
            initial,
            revision.manual().inputs(),
            60);
    var job = id(command, "job_id");
    var original =
        db().sql("SELECT payload::text FROM outbox WHERE job_id=?")
            .param(job)
            .query(String.class)
            .single();
    for (int i = 0; i < 2; i++) {
      assertThat(
              db().sql("UPDATE outbox SET next_attempt_at='-infinity' WHERE job_id=?")
                  .param(job)
                  .update())
          .isOne();
      assertThat(publisher.publishNext()).isTrue();
    }
    var sent = ArgumentCaptor.forClass(String.class);
    verify(sender, times(2)).send(eq("ingestion"), sent.capture());
    assertThat(sent.getAllValues()).containsExactly(original, original);
    assertThat(operations(change, "REPLACE")).containsExactly(command);
    assertThat(operations(change, "END_CHANGE")).isEmpty();
    assertThat(revision.activeV1(project)).isTrue();
    var changes =
        db().sql("SELECT job_id FROM job WHERE project_id=? AND job_type='CHANGE'")
            .param(project)
            .query(UUID.class)
            .list();
    return Map.of(
        "sameEnvelope",
        sent.getAllValues().getFirst().equals(sent.getValue()),
        "newChange",
        !changes.equals(List.of(change)));
  }

  private ObjectNode abandoned(UUID change, ObjectNode command) {
    var delayed =
        Messages.example("dataset-end-change", Instant.now())
            .put("parent_job_id", change.toString());
    var request = (ObjectNode) delayed.get("payload");
    request
        .put("change_job_id", change.toString())
        .set("project_id", command.get("payload").get("project_id"));
    var job = id(delayed, "job_id");
    // COMPLETED는 이미 발행된 상태다. 뒤늦게 돌아온 별도 ABANDONED의 결과만 재조정한다.
    db().sql(
            """
            INSERT INTO job(job_id,parent_job_id,project_id,analysis_id,job_type,status)
            SELECT ?,job_id,project_id,analysis_id,'DATASET_APPLY','QUEUED' FROM job WHERE job_id=?
            """)
        .params(job, change)
        .update();
    db().sql(
            """
            INSERT INTO outbox(event_id,job_id,message_type,payload,worker_queue,published_at)
            VALUES (?,?,'dataset.apply',CAST(? AS jsonb),'ingestion',clock_timestamp())
            """)
        .params(UUID.randomUUID(), job, delayed.toString())
        .update();
    var event = Messages.resultFor(delayed, "dataset-end-result");
    var failure = event.putObject("payload");
    failure.set("project_id", request.get("project_id"));
    failure
        .put("change_job_id", change.toString())
        .put("operation", "END_CHANGE")
        .put("status", "FAILED")
        .putObject("error")
        .put("code", "ALREADY_APPLIED")
        .put("message", "이미 적용된 변경은 포기할 수 없습니다.")
        .putObject("details")
        .set("applied_job_id", command.get("job_id"));
    return event;
  }

  private ObjectNode completed(UUID change) {
    var end =
        db().sql(
                """
                SELECT v.end_job_id FROM revision_preparation v JOIN approved_change a USING(change_job_id)
                JOIN project p ON p.project_id=a.project_id
                WHERE v.change_job_id=? AND v.status='ENDING' AND p.current_job_id=v.change_job_id
                  AND a.end_confirmed_at IS NULL
                """)
            .param(change)
            .query(UUID.class)
            .single();
    var completed =
        operations(change, "END_CHANGE").stream()
            .filter(c -> "COMPLETED".equals(c.get("payload").get("disposition").stringValue()))
            .toList();
    assertThat(completed).hasSize(1);
    assertThat(id(completed.getFirst(), "job_id")).isEqualTo(end);
    return completed.getFirst();
  }

  private void close(UUID change, ObjectNode end) {
    var event = Messages.resultFor(end, "dataset-end-result");
    var result = (ObjectNode) event.get("payload");
    result.set("project_id", end.get("payload").get("project_id"));
    result
        .put("change_job_id", change.toString())
        .put("disposition", "COMPLETED")
        .put("replace_committed", true)
        .put("dataset_revision", 21)
        .putArray("committed_appends");
    assertThat(results.receive(event)).isEqualTo(Outcome.ACCEPTED);
    assertThat(results.receive(event)).isEqualTo(Outcome.DUPLICATE);
    assertThat(
            db().sql(
                    """
                    SELECT v.status='CLOSED' AND j.status='SUCCEEDED' AND p.current_job_id IS NULL
                      AND a.end_confirmed_at IS NOT NULL
                    FROM revision_preparation v JOIN approved_change a USING(change_job_id)
                    JOIN project p ON p.project_id=a.project_id JOIN job j ON j.job_id=a.change_job_id
                    WHERE v.change_job_id=?
                    """)
                .param(change)
                .query(Boolean.class)
                .single())
        .isTrue();
    assertThat(completedCount(change)).isOne();
  }

  private long completedCount(UUID change) {
    return operations(change, "END_CHANGE").stream()
        .filter(c -> "COMPLETED".equals(c.get("payload").get("disposition").stringValue()))
        .count();
  }

  private int activeVersion(UUID project) {
    var versions =
        db().sql(
                """
                SELECT c.schema_version FROM project_source s JOIN field_connector c USING(project_source_id)
                WHERE s.project_id=? AND s.status='ACTIVE' AND s.connector_revision=3
                  AND c.connector_revision=s.connector_revision AND c.selector='.approved-title'
                """)
            .param(project)
            .query(Integer.class)
            .list();
    assertThat(versions).containsExactly(2, 2);
    return versions.getFirst();
  }

  private List<ObjectNode> operations(UUID change, String operation) {
    return revision.commands(change, "dataset.apply").stream()
        .filter(c -> operation.equals(c.get("payload").get("operation").stringValue()))
        .toList();
  }

  private JdbcClient db() {
    return revision.fixture().db();
  }

  private static UUID id(JsonNode node, String key) {
    return UUID.fromString(node.get(key).stringValue());
  }
}
