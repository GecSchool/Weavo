package com.weavo.control.collection;

import static org.assertj.core.api.Assertions.assertThat;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.control.collection.application.AppendResults;
import com.weavo.control.collection.application.IssueObservations;
import com.weavo.testing.Messages;
import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 0건 관찰과 완료 이벤트의 순서가 달라도 프로젝트 출처별 문제와 알림은 하나다. */
public record ZeroIssueProbe(CollectionResultProbe fixture, IssueObservations observations) {
  private static final String EMPTY_LIST = "collection-empty-list";
  private static final String EMPTY_VALUES = "collection-empty-extraction-null-skips";

  public Object observe(JsonNode input) {
    return fixture
        .transactions()
        .execute(tx -> {
          tx.setRollbackOnly();
          return exercise(input, null);
        });
  }

  public void verifyScope() {
    fixture
        .transactions()
        .executeWithoutResult(tx -> {
          tx.setRollbackOnly();
          var input = fixture.json().createObjectNode();
          input.putArray("canIngest").add(false).add(false);
          var command = fixture.enqueue(input, null);
          var targets = command.path("payload").get("projects");
          var first = id(targets.get(0), "project_source_id");
          var second = id(targets.get(1), "project_source_id");
          var attempt = UUID.randomUUID();
          assertThat(fixture.leases().claim("COLLECTION", id(command, "job_id"), attempt).status())
              .isEqualTo("ACQUIRED");
          var specific = Messages.resultFor(command, EMPTY_VALUES);
          ((ObjectNode) specific.get("payload")).put("attempt_id", attempt.toString());
          assertThat(observations.receive(specific)).isEqualTo(Outcome.ACCEPTED);
          assertThat(open(first)).isOne();
          assertThat(open(second)).isZero();
          var shared = copy(Messages.resultFor(command, EMPTY_LIST));
          ((ObjectNode) shared.get("payload")).put("attempt_id", attempt.toString());
          assertThat(observations.receive(shared)).isEqualTo(Outcome.ACCEPTED);
          assertThat(observations.receive(copy(shared))).isEqualTo(Outcome.ACCEPTED);
          assertThat(open(first)).isEqualTo(2);
          assertThat(open(second)).isOne();
        });
  }

  public void verifyInitial() {
    fixture
        .transactions()
        .executeWithoutResult(tx -> {
          tx.setRollbackOnly();
          var change = UUID.randomUUID();
          exercise(
              fixture.json().createObjectNode().put("message", EMPTY_LIST).put("email", false),
              change);
          assertThat(
                  fixture
                      .db()
                      .sql(
                          """
                          SELECT o.payload->'payload'->>'disposition' FROM outbox o JOIN job j USING(job_id)
                          WHERE j.parent_job_id=? AND o.payload->'payload'->>'operation'='END_CHANGE'
                          """)
                      .param(change)
                      .query(String.class)
                      .single())
              .isEqualTo("ABANDONED");
        });
  }

  private Object exercise(JsonNode input, UUID change) {
    var db = fixture.db();
    var command = fixture.enqueue(input, change);
    var job = id(command, "job_id");
    var source = id(command.get("payload"), "source_id");
    var target = command.path("payload").get("projects").get(0);
    var project = id(target, "project_id");
    var link = id(target, "project_source_id");
    db.sql("UPDATE project SET email_enabled=? WHERE project_id=?")
        .params(input.get("email").booleanValue(), project)
        .update();
    var previous =
        Messages.example("collection.completed").path("payload").get("snapshot_ref").toString();
    db.sql("UPDATE shared_source SET latest_snapshot_ref=CAST(? AS jsonb) WHERE source_id=?")
        .params(previous, source)
        .update();

    var issue = Messages.resultFor(command, input.path("message").asString(EMPTY_VALUES));
    var notice = (ObjectNode) issue.get("payload");
    var completion = fixture.completed(command, fixture.json().createObjectNode());
    var payload = (ObjectNode) completion.get("payload");
    notice.set("attempt_id", payload.get("attempt_id"));
    assertThat(fixture.leases().claim("COLLECTION", job, id(notice, "attempt_id")).status())
        .isEqualTo("ACQUIRED");
    String code = notice.path("error").get("code").stringValue();
    boolean emptyList = "EMPTY_LIST".equals(code);
    payload
        .put("status", "FAILED")
        .putNull("snapshot_ref")
        .put("stop_reason", emptyList ? "EMPTY_LIST" : "END_OF_LIST")
        .put("list_item_count", emptyList ? 0 : 2);
    payload.set("error", notice.get("error"));
    var row = (ObjectNode) payload.get("project_results").get(0);
    row.put("status", "FAILED").put("can_ingest", false);
    row.set("error", notice.get("error"));
    if (emptyList) row.putNull("normal_extracted_record_count");
    else
      row.put("normal_extracted_record_count", input.path("normal").asInt(0))
          .put("null_skipped_record_count", 2);

    var stale = copy(issue);
    ((ObjectNode) stale.get("payload")).put("attempt_id", UUID.randomUUID().toString());
    assertThat(observations.receive(stale)).isEqualTo(Outcome.STALE);
    var old = copy(issue);
    ((ObjectNode) old.get("payload"))
        .put(emptyList ? "navigation_revision" : "connector_revision", 1);
    assertThat(observations.receive(old)).isEqualTo(Outcome.STALE);
    assertThat(open(link)).isZero();
    if (input.has("order")) {
      assertThat(fixture.results().receive(completion)).isEqualTo(Outcome.ACCEPTED);
      assertThat(open(link)).isOne();
      assertThat(observations.receive(issue)).isEqualTo(Outcome.STALE);
    } else {
      assertThat(observations.receive(issue)).isEqualTo(Outcome.ACCEPTED);
      assertThat(observations.receive(issue)).isEqualTo(Outcome.DUPLICATE);
      assertThat(open(link)).isOne();
      if (change != null)
        assertThat(
                db.sql(
                        "SELECT count(*) FROM job WHERE parent_job_id=? AND job_type='DATASET_APPLY'")
                    .param(change)
                    .query(Integer.class)
                    .single())
            .isZero();
      assertThat(fixture.results().receive(completion)).isEqualTo(Outcome.ACCEPTED);
    }
    assertThat(fixture.results().receive(completion)).isEqualTo(Outcome.DUPLICATE);
    assertThat(observations.receive(copy(issue))).isEqualTo(Outcome.STALE);
    assertThat(
            db.sql(
                    """
                    SELECT recheck_allowed FROM source_issue WHERE project_source_id=? AND code=? AND resolved_at IS NULL
                    """)
                .params(link, code)
                .query(Boolean.class)
                .single())
        .isTrue();
    int emails =
        db.sql(
                """
                SELECT count(*) FROM issue_notification n JOIN source_issue i USING(issue_id)
                WHERE i.project_source_id=?
                """)
            .param(link)
            .query(Integer.class)
            .single();
    int issues = open(link);
    int removed =
        db.sql(
                """
                SELECT 1-count(*) FROM shared_source s JOIN project_source p USING(source_id)
                WHERE s.source_id=? AND p.project_source_id=? AND s.latest_snapshot_ref=CAST(? AS jsonb)
                """)
            .params(source, link, previous)
            .query(Integer.class)
            .single();
    assertThat(
            db.sql(
                    """
                    SELECT count(*) FROM job WHERE parent_job_id=? AND job_type='INGESTION'
                    """)
                .param(job)
                .query(Integer.class)
                .single())
        .isZero();
    boolean repair =
        db.sql(
                """
                SELECT EXISTS(SELECT 1 FROM job WHERE (project_id=? OR source_id=?)
                  AND (job_type LIKE '%REPAIR%' OR job_type='ANALYSIS') AND status IN ('QUEUED','RUNNING'))
                """)
            .params(project, source)
            .query(Boolean.class)
            .single();
    assertThat(repair).isFalse();
    assertThat(removed).isZero();
    if (input.has("order")) return Map.of("issues", issues, "emails", emails);
    if (emptyList)
      return Map.of(
          "issues", issues, "emails", emails, "removed", removed, "automaticRepair", repair);
    return Map.of("issues", issues, "emails", emails, "removed", removed);
  }

  public void verifyIngestion() {
    fixture
        .transactions()
        .executeWithoutResult(tx -> {
          tx.setRollbackOnly();
          var collection = fixture.collect(null, 1);
          var job =
              fixture
                  .db()
                  .sql("SELECT ingestion_job_id FROM job_project_result WHERE job_id=?")
                  .param(collection)
                  .query(UUID.class)
                  .single();
          var event = Messages.example(EMPTY_VALUES).put("job_id", job.toString());
          var payload = (ObjectNode) event.get("payload");
          payload.put("reporting_service", "INGESTION");
          payload.remove("attempt_id");
          payload.remove("navigation_revision");
          var link = id(payload, "project_source_id");
          var stale = copy(event);
          ((ObjectNode) stale.get("payload"))
              .put("project_source_id", UUID.randomUUID().toString());
          assertThat(observations.receive(stale)).isEqualTo(Outcome.STALE);
          fixture
              .db()
              .sql("UPDATE project_source SET connector_revision=3 WHERE project_source_id=?")
              .param(link)
              .update();
          assertThat(observations.receive(copy(event))).isEqualTo(Outcome.STALE);
          fixture
              .db()
              .sql("UPDATE project_source SET connector_revision=2 WHERE project_source_id=?")
              .param(link)
              .update();
          assertThat(open(link)).isZero();
          assertThat(observations.receive(event)).isEqualTo(Outcome.ACCEPTED);
          assertThat(observations.receive(event)).isEqualTo(Outcome.DUPLICATE);
          assertThat(open(link)).isOne();
        });
  }

  public void verifyLateAppendIssue(AppendResults appends) {
    fixture
        .transactions()
        .executeWithoutResult(tx -> {
          tx.setRollbackOnly();
          var db = fixture.db();
          var scheduled = fixture.collect(null, 1);
          var issue = completeWithSkippedField(scheduled, appends);
          var target = issue.get("payload");
          var link = id(target, "project_source_id");
          var zero =
              Messages.example(EMPTY_VALUES).put("job_id", issue.get("job_id").stringValue());
          var payload = (ObjectNode) zero.get("payload");
          payload.put("reporting_service", "INGESTION");
          payload.remove("attempt_id");
          payload.remove("navigation_revision");
          assertThat(observations.receive(zero)).isEqualTo(Outcome.STALE);
          assertThat(open(link)).isZero();
          assertThat(observations.receive(issue)).isEqualTo(Outcome.ACCEPTED);
          assertThat(observations.receive(issue)).isEqualTo(Outcome.DUPLICATE);
          assertThat(open(link)).isOne();
          assertReported(scheduled, link, issue);

          // 같은 트랜잭션의 now()는 고정이므로 두 수집 회차가 서로 다른 시각에 시작되도록 한다.
          db.sql("UPDATE job SET created_at=created_at-interval '1 hour' WHERE job_id=?")
              .param(scheduled)
              .update();
          var manual = UUID.randomUUID();
          var request =
              Messages.example("collection.execute", Instant.now())
                  .put("job_id", manual.toString());
          ((ObjectNode) request.get("payload"))
              .put("execution_reason", "MANUAL")
              .put("max_duration_seconds", 60);
          fixture
              .ledger()
              .enqueue(
                  id(target, "project_id"),
                  id(target, "source_id"),
                  null,
                  new CommandEnvelope<>(
                      1,
                      "collection.execute",
                      manual.toString(),
                      null,
                      request.get("requested_at").stringValue(),
                      request.get("expires_at").stringValue(),
                      request.get("payload")));
          db.sql(
                  "INSERT INTO job_project_result(job_id,project_source_id,status) VALUES(?,?,'QUEUED')")
              .params(manual, link)
              .update();
          var result = copy(fixture.completed(request, fixture.json().createObjectNode()));
          assertThat(
                  fixture
                      .leases()
                      .claim("COLLECTION", manual, id(result.get("payload"), "attempt_id"))
                      .status())
              .isEqualTo("ACQUIRED");
          assertThat(fixture.results().receive(result)).isEqualTo(Outcome.ACCEPTED);
          var current = completeWithSkippedField(manual, appends);
          assertThat(observations.receive(copy(issue))).isEqualTo(Outcome.STALE);
          var unrelated = copy(current);
          ((ObjectNode) unrelated.get("payload"))
              .putArray("field_ids")
              .add(UUID.randomUUID().toString());
          assertThat(observations.receive(unrelated)).isEqualTo(Outcome.STALE);
          assertReported(scheduled, link, issue);
          assertThat(observations.receive(current)).isEqualTo(Outcome.ACCEPTED);
          assertThat(observations.receive(current)).isEqualTo(Outcome.DUPLICATE);
          assertReported(manual, link, current);
          assertThat(open(link)).isOne();
          assertThat(
                  db.sql(
                          "SELECT code FROM source_issue WHERE project_source_id=? AND resolved_at IS NULL")
                      .param(link)
                      .query(String.class)
                      .single())
              .isEqualTo("FIELD_EXTRACTION_FAILED");
        });
  }

  private void assertReported(UUID collection, UUID link, JsonNode notice) {
    var expected =
        fixture
            .json()
            .createObjectNode()
            .put("collection_job_id", collection.toString())
            .put("source_job_id", notice.get("job_id").stringValue())
            .put("reported", true)
            .put("scope", "PROJECT_SOURCE")
            .put("stage", "FINAL_EXTRACTION");
    expected.set("field_ids", notice.path("payload").get("field_ids"));
    assertThat(evidence(link)).isEqualTo(expected);
  }

  private JsonNode evidence(UUID link) {
    return fixture
        .db()
        .sql(
            """
            SELECT evidence::text FROM source_issue
            WHERE project_source_id=? AND resolved_at IS NULL
            """)
        .param(link)
        .query((r, n) -> fixture.json().readTree(r.getString(1)))
        .single();
  }

  public void verifyNavigationFailure(boolean shared) {
    fixture
        .transactions()
        .executeWithoutResult(tx -> {
          tx.setRollbackOnly();
          var input = fixture.json().createObjectNode();
          var command = fixture.enqueue(input, null);
          var job = id(command, "job_id");
          var target = command.path("payload").get("projects").get(0);
          var link = id(target, "project_source_id");
          var completion = fixture.completed(command, input);
          var payload = (ObjectNode) completion.get("payload");
          var attempt = id(payload, "attempt_id");
          assertThat(fixture.leases().claim("COLLECTION", job, attempt).status())
              .isEqualTo("ACQUIRED");
          var error =
              fixture
                  .json()
                  .createObjectNode()
                  .put("code", "NAVIGATION_FAILED")
                  .put("stage", shared ? "LIST_NAVIGATION" : "DETAIL_NAVIGATION")
                  .put("message", "이동 실패");
          var details = error.putObject("details");
          var field = target.path("schema").get("fields").get(0).get("field_id");
          if (!shared) details.putArray("field_ids").add(field);
          payload.put("status", "FAILED").put("stop_reason", "NAVIGATION_FAILED");
          payload.putNull("snapshot_ref");
          payload.set("error", error);
          var row = (ObjectNode) payload.get("project_results").get(0);
          row.put("status", "FAILED")
              .put("can_ingest", false)
              .putNull("normal_extracted_record_count");
          row.set("error", error);
          assertThat(fixture.results().receive(completion)).isEqualTo(Outcome.ACCEPTED);
          assertThat(fixture.results().receive(copy(completion))).isEqualTo(Outcome.DUPLICATE);
          var saved = evidence(link);
          assertThat(id(saved, "source_job_id")).isEqualTo(job);
          assertThat(saved.path("scope").stringValue())
              .isEqualTo(shared ? "SOURCE" : "PROJECT_SOURCE");
          assertThat(saved.path("reported").booleanValue()).isFalse();
          assertThat(saved.get("field_ids").size()).isEqualTo(shared ? 0 : 1);
          if (!shared) assertThat(saved.get("field_ids").get(0)).isEqualTo(field);
        });
  }

  public void verifyFailedAppend(AppendResults appends, boolean reported) {
    fixture
        .transactions()
        .executeWithoutResult(tx -> {
          tx.setRollbackOnly();
          var collection = fixture.collect(null, 1);
          var command = appendCommand(collection);
          var event = copy(Messages.resultFor(command, "ingestion.completed"));
          var payload = (ObjectNode) event.get("payload");
          var link = id(payload, "project_source_id");
          payload.put("status", "FAILED").putNull("dataset_revision");
          payload.put("normal_extracted_record_count", 0);
          var error =
              payload
                  .putObject("error")
                  .put("code", "PARSER_FAILED")
                  .put("stage", "FINAL_EXTRACTION")
                  .put("message", "변환 실패");
          error.putObject("details").put("reason", "test");
          var notice = fieldNotice(command);
          if (reported) {
            ((ObjectNode) notice.path("payload").get("error")).put("code", "PARSER_FAILED");
            assertThat(observations.receive(notice)).isEqualTo(Outcome.ACCEPTED);
          }
          assertThat(appends.receive(event)).isEqualTo(Outcome.ACCEPTED);
          if (reported) assertReported(collection, link, notice);
          var saved = evidence(link);
          assertThat(id(saved, "collection_job_id")).isEqualTo(collection);
          assertThat(id(saved, "source_job_id")).isEqualTo(id(command, "job_id"));
          assertThat(saved.path("scope").stringValue()).isEqualTo("PROJECT_SOURCE");
          assertThat(saved.path("stage").stringValue()).isEqualTo("FINAL_EXTRACTION");
          assertThat(saved.has("details")).isFalse();
          assertThat(saved.has("message")).isFalse();
          if (!reported) {
            assertThat(saved.path("reported").booleanValue()).isFalse();
            assertThat(observations.receive(copy(notice))).isEqualTo(Outcome.STALE);
            ((ObjectNode) notice.path("payload").get("error")).put("code", "PARSER_FAILED");
            assertThat(observations.receive(notice)).isEqualTo(Outcome.ACCEPTED);
            assertThat(observations.receive(notice)).isEqualTo(Outcome.DUPLICATE);
            assertReported(collection, link, notice);
          }
        });
  }

  private ObjectNode completeWithSkippedField(UUID collection, AppendResults appends) {
    var request = appendCommand(collection);
    var success = copy(Messages.resultFor(request, "ingestion.completed"));
    ((ObjectNode) success.get("payload")).put("invalid_record_count", 1);
    assertThat(appends.receive(success)).isEqualTo(Outcome.ACCEPTED);
    return fieldNotice(request);
  }

  private ObjectNode fieldNotice(ObjectNode request) {
    var issue =
        copy(Messages.example("job.issue.detected"))
            .put("job_id", request.get("job_id").stringValue());
    var data = (ObjectNode) issue.get("payload");
    data.put("reporting_service", "INGESTION");
    data.remove("attempt_id");
    data.remove("navigation_revision");
    data.putArray("field_ids")
        .add(request.path("payload").path("schema").path("fields").get(0).get("field_id"));
    ((ObjectNode) data.get("error")).put("stage", "FINAL_EXTRACTION");
    return issue;
  }

  private ObjectNode appendCommand(UUID collection) {
    return fixture
        .db()
        .sql(
            """
            SELECT o.payload::text FROM outbox o JOIN job j USING(job_id)
            WHERE j.parent_job_id=? AND o.message_type='ingestion.execute'
            """)
        .param(collection)
        .query((r, n) -> (ObjectNode) fixture.json().readTree(r.getString(1)))
        .single();
  }

  private int open(UUID link) {
    return fixture
        .db()
        .sql("SELECT count(*) FROM source_issue WHERE project_source_id=? AND resolved_at IS NULL")
        .param(link)
        .query(Integer.class)
        .single();
  }

  private static ObjectNode copy(ObjectNode event) {
    return event.deepCopy().put("event_id", UUID.randomUUID().toString());
  }

  private static UUID id(JsonNode node, String field) {
    return UUID.fromString(node.get(field).stringValue());
  }
}
