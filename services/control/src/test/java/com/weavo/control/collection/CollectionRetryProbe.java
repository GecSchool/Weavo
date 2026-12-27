package com.weavo.control.collection;

import static org.assertj.core.api.Assertions.assertThat;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 수집 시도 종료 후의 재수집과 같은 결과의 중복 수신을 구분한다. */
public record CollectionRetryProbe(CollectionResultProbe fixture) {
  public Object observe(JsonNode input) {
    return fixture
        .transactions()
        .execute(tx -> {
          tx.setRollbackOnly();
          var command = fixture.enqueue(input, null);
          assertThat(input.get("snapshot").booleanValue()).isFalse();
          fail(
              command,
              "SITE_UNAVAILABLE",
              input.get("retryable").booleanValue(),
              input.get("budget").booleanValue());
          var retry = retryOf(command);
          checkRetry(command, retry);
          return Map.of("retryCollection", retry != null, "repair", hasAnalysis(command));
        });
  }

  public void verifyLimits() {
    verifyJoinedRequests();
    declined("SITE_UNAVAILABLE", false, true);
    declined("SITE_UNAVAILABLE", true, false);
    declined("ACCESS_BLOCKED", false, true);
    fixture
        .transactions()
        .executeWithoutResult(tx -> {
          tx.setRollbackOnly();
          var change = UUID.randomUUID();
          var command = fixture.enqueue(fixture.json().createObjectNode(), change);
          fail(command, "SITE_UNAVAILABLE", true, true);
          var retry = retryOf(command);
          checkRetry(command, retry);
          assertThat(retry.get("parent_job_id").stringValue()).isEqualTo(change.toString());
          assertThat(
                  fixture
                      .db()
                      .sql(
                          """
                          SELECT l.collection_job_id FROM job_execution_link l JOIN job j ON j.job_id=l.request_job_id
                          WHERE j.job_id=? AND j.status='RUNNING'
                          """)
                      .param(change)
                      .query(UUID.class)
                      .list())
              .containsExactly(id(retry));
          assertThat(endDisposition(change)).isNull();
          fail(retry, "SITE_UNAVAILABLE", true, true);
          assertThat(retryOf(retry)).isNull();
          assertThat(collections(command)).isEqualTo(2);
          assertThat(endDisposition(change)).isEqualTo("ABANDONED");
          assertThat(hasAnalysis(command)).isFalse();
        });
  }

  private void verifyJoinedRequests() {
    fixture
        .transactions()
        .executeWithoutResult(tx -> {
          tx.setRollbackOnly();
          var command = fixture.enqueue(fixture.json().createObjectNode(), null);
          var project = command.path("payload").path("projects").get(0);
          var link = UUID.fromString(project.get("project_source_id").stringValue());
          var request = UUID.randomUUID();
          var db = fixture.db();
          db.sql(
                  "INSERT INTO job(job_id,project_id,job_type,status) VALUES(?,?,'MANUAL','RUNNING')")
              .params(request, UUID.fromString(project.get("project_id").stringValue()))
              .update();
          db.sql(
                  "INSERT INTO job_project_result(job_id,project_source_id,status) VALUES(?,?,'RUNNING')")
              .params(request, link)
              .update();
          db.sql(
                  "INSERT INTO job_execution_link(request_job_id,collection_job_id,project_source_id,status) VALUES(?,?,?,'RUNNING')")
              .params(request, id(command), link)
              .update();
          db.sql(
                  "INSERT INTO collection_schedule_slot(source_id,scheduled_at,collection_job_id) VALUES(?,clock_timestamp(),?)")
              .params(source(command), id(command))
              .update();
          db.sql(
                  """
                  INSERT INTO source_issue(issue_id,project_id,project_source_id,code,recheck_allowed,evidence,occurred_at)
                  SELECT ?,project_id,?,'BROWSER_FAILED',false,jsonb_build_object('collection_job_id',CAST(? AS text)),clock_timestamp()
                  FROM job WHERE job_id=?
                  """)
              .params(UUID.randomUUID(), link, id(command), request)
              .update();
          fail(command, "BROWSER_FAILED", true, true);
          var retry = retryOf(command);
          checkRetry(command, retry);
          assertThat(
                  db.sql(
                          """
                          SELECT l.collection_job_id FROM job_execution_link l JOIN job j ON j.job_id=l.request_job_id
                          JOIN collection_schedule_slot s ON s.collection_job_id=l.collection_job_id
                          WHERE j.job_id=? AND j.status='RUNNING' AND l.status='QUEUED'
                          """)
                      .param(request)
                      .query(UUID.class)
                      .list())
              .containsExactly(id(retry));
          var input =
              fixture
                  .json()
                  .createObjectNode()
                  .put("stopReason", "NO_CHANGE")
                  .put("newBeforeStop", 0);
          input.putArray("canIngest").add(false);
          var success = fixture.completed(retry, input);
          var attempt = UUID.fromString(success.path("payload").get("attempt_id").stringValue());
          assertThat(fixture.leases().claim("COLLECTION", id(retry), attempt).status())
              .isEqualTo("ACQUIRED");
          assertThat(fixture.results().receive(success)).isEqualTo(Outcome.ACCEPTED);
          assertThat(
                  db.sql("SELECT status FROM job WHERE job_id=?")
                      .param(request)
                      .query(String.class)
                      .single())
              .isEqualTo("SUCCEEDED");
          assertThat(
                  db.sql(
                          "SELECT resolved_at IS NOT NULL FROM source_issue WHERE project_source_id=? AND code='BROWSER_FAILED'")
                      .param(link)
                      .query(Boolean.class)
                      .single())
              .isTrue();
        });
  }

  private String endDisposition(UUID change) {
    return fixture
        .db()
        .sql(
            """
            SELECT o.payload->'payload'->>'disposition' FROM outbox o JOIN job j USING(job_id)
            WHERE j.parent_job_id=? AND o.payload->'payload'->>'operation'='END_CHANGE'
            """)
        .param(change)
        .query(String.class)
        .optional()
        .orElse(null);
  }

  private void declined(String code, boolean retryable, boolean budget) {
    fixture
        .transactions()
        .executeWithoutResult(tx -> {
          tx.setRollbackOnly();
          var command = fixture.enqueue(fixture.json().createObjectNode(), null);
          fail(command, code, retryable, budget);
          assertThat(retryOf(command)).isNull();
          assertThat(hasAnalysis(command)).isFalse();
          assertThat(collections(command)).isOne();
        });
  }

  private void fail(ObjectNode command, String code, boolean retryable, boolean budget) {
    var event = fixture.completed(command, fixture.json().createObjectNode());
    var payload = (ObjectNode) event.get("payload");
    var attempt = UUID.fromString(payload.get("attempt_id").stringValue());
    assertThat(fixture.leases().claim("COLLECTION", id(command), attempt).status())
        .isEqualTo("ACQUIRED");
    if (!budget) {
      var finish =
          Instant.parse(payload.get("started_at").stringValue())
              .plusSeconds(command.path("payload").get("max_duration_seconds").intValue());
      payload.put("finished_at", finish.toString());
      event.put("occurred_at", finish.plusSeconds(1).toString());
    }
    payload
        .put("status", "FAILED")
        .putNull("snapshot_ref")
        .putNull("list_item_count")
        .put("stop_reason", "ACCESS_BLOCKED".equals(code) ? code : "TECHNICAL_FAILURE");
    var error =
        payload
            .putObject("error")
            .put("code", code)
            .put("stage", "LIST_ACCESS")
            .put("message", "목록을 가져오지 못했습니다.")
            .put("retryable", retryable);
    error.putObject("details");
    for (var row : payload.get("project_results")) {
      ((ObjectNode) row)
          .put("status", "FAILED")
          .put("can_ingest", false)
          .putNull("normal_extracted_record_count")
          .set("error", error);
    }
    assertThat(fixture.results().receive(event)).isEqualTo(Outcome.ACCEPTED);
    assertThat(fixture.results().receive(event)).isEqualTo(Outcome.DUPLICATE);
    assertThat(
            fixture
                .db()
                .sql("SELECT count(*) FROM job WHERE parent_job_id=? AND job_type='INGESTION'")
                .param(id(command))
                .query(Integer.class)
                .single())
        .isZero();
  }

  private ObjectNode retryOf(ObjectNode command) {
    return fixture
        .db()
        .sql(
            """
            SELECT o.payload::text FROM collection_retry r JOIN outbox o ON o.job_id=r.retry_job_id
            WHERE r.original_job_id=? AND o.message_type='collection.execute'
            """)
        .param(id(command))
        .query((rs, n) -> (ObjectNode) fixture.json().readTree(rs.getString(1)))
        .optional()
        .orElse(null);
  }

  private void checkRetry(ObjectNode command, ObjectNode retry) {
    assertThat(retry).isNotNull();
    assertThat(id(retry)).isNotEqualTo(id(command));
    var before = command.path("payload");
    var after = retry.path("payload");
    for (var key :
        new String[] {
          "execution_reason", "source_id", "navigation_revision", "navigation", "projects"
        }) assertThat(after.get(key)).isEqualTo(before.get(key));
    assertThat(after.get("max_duration_seconds").intValue())
        .isBetween(1, before.get("max_duration_seconds").intValue() - 60);
    assertThat(collections(command)).isEqualTo(2);
  }

  private boolean hasAnalysis(ObjectNode command) {
    return fixture
        .db()
        .sql(
            """
            SELECT EXISTS(SELECT 1 FROM outbox o JOIN job j USING(job_id)
              WHERE o.message_type='analysis.execute' AND (j.source_id=? OR j.project_id=?))
            """)
        .params(
            source(command),
            UUID.fromString(
                command.path("payload").path("projects").get(0).get("project_id").stringValue()))
        .query(Boolean.class)
        .single();
  }

  private int collections(ObjectNode command) {
    return fixture
        .db()
        .sql("SELECT count(*) FROM job WHERE source_id=? AND job_type='COLLECTION'")
        .param(source(command))
        .query(Integer.class)
        .single();
  }

  private static UUID id(ObjectNode command) {
    return UUID.fromString(command.get("job_id").stringValue());
  }

  private static UUID source(ObjectNode command) {
    return UUID.fromString(command.path("payload").get("source_id").stringValue());
  }
}
