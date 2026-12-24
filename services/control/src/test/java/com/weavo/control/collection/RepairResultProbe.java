package com.weavo.control.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.control.analysis.infrastructure.AnalysisObjects;
import com.weavo.control.collection.application.RepairResults;
import com.weavo.control.collection.domain.LatestRecordCoverage.Target;
import com.weavo.testing.Messages;
import com.weavo.testing.StorageExamples;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 공유 탐색의 프로젝트별 검토와 개별 커넥터의 승인 대기를 실제 수집부터 검증한다. */
public record RepairResultProbe(
    RepairRequestProbe requests, RepairResults results, AnalysisObjects objects) {

  public Object observe(JsonNode input) {
    boolean shared = input.has("mismatch");
    return requests.withAnalysis(
        shared, (command, targets) -> exercise(command, targets, shared, true));
  }

  public void verifySuccess() {
    for (boolean shared : List.of(true, false)) withVerified(shared, (source, targets) -> null);
  }

  Object withVerified(boolean shared, BiFunction<UUID, List<Target>, Object> afterVerification) {
    return requests.withAnalysis(
        shared,
        (command, targets) -> {
          exercise(command, targets, shared, false);
          var source = id(command.get("payload").get("failure_context"), "source_id");
          return afterVerification.apply(source, targets);
        });
  }

  private Object exercise(
      ObjectNode command, List<Target> targets, boolean shared, boolean review) {
    var fixture = requests.fixture();
    var db = fixture.db();
    var request = command.get("payload");
    var source = id(request.get("failure_context"), "source_id");
    var job = id(command, "job_id");
    var attempt = UUID.randomUUID();
    var oldRules = active(source);
    assertThat(oldRules).hasSize(2);
    assertThat(fixture.leases().claim("ANALYSIS", job, attempt).status()).isEqualTo("ACQUIRED");
    var event = Messages.resultFor(command, "analysis.completed");
    var payload = (ObjectNode) event.get("payload");
    for (var key : List.of("analysis_id", "project_id", "purpose", "revision"))
      payload.set(key, request.get(key));
    payload
        .put("attempt_id", attempt.toString())
        .put("schema_change_required", review)
        .putNull("recommendation_sample_count");
    var rows = payload.putArray("source_results");
    var baselines = request.get("recovery_baselines");
    assertThat(baselines.size()).isEqualTo(shared ? 2 : 1);
    for (var baseline : baselines) {
      boolean failed =
          shared
              && review
              && id(baseline, "project_source_id").equals(targets.get(1).projectSourceId());
      var row = rows.addObject();
      sample(row, baseline, job, attempt, id(payload, "analysis_id"), failed);
      if (failed) payload.set("error", row.get("error"));
    }
    if (shared && review) {
      payload.put("status", "FAILED").putNull("candidate");
    } else {
      var candidate = request.get("current_candidate").deepCopy();
      for (var config : candidate.get("source_configs")) {
        if (shared)
          ((ObjectNode) config.get("navigation").get("pagination")).put("selector", ".next-page");
        else ((ObjectNode) config.get("field_connectors").get(0)).put("selector", ".new-title");
      }
      if (review)
        ((ObjectNode) candidate.get("schema").get("fields").get(0)).put("nullable", false);
      payload.set("candidate", candidate);
    }

    var old = event.deepCopy().put("event_id", UUID.randomUUID().toString());
    ((ObjectNode) old.get("payload")).put("attempt_id", UUID.randomUUID().toString());
    assertThat(results.receive(old)).isEqualTo(Outcome.STALE);
    assertThat(state(job)).isEqualTo("ANALYZING");
    assertThat(results.receive(event)).isEqualTo(Outcome.ACCEPTED);
    assertThat(results.receive(event)).isEqualTo(Outcome.DUPLICATE);
    for (var row : rows) {
      if (shared && review && row.get("error").isNull()) continue;
      var ref = row.get("sample_ref");
      verify(objects).read(ref, ref.get("key").stringValue());
    }
    boolean changed = !oldRules.equals(active(source));
    assertThat(changed).isFalse();
    assertThat(state(job))
        .isEqualTo(!review ? "VERIFIED" : shared ? "PROJECT_REVIEW" : "APPROVAL_REQUIRED");
    assertThat(
            db.sql(
                    """
                    SELECT count(*) FROM job WHERE source_id=? AND job_type='COLLECTION'
                    """)
                .param(source)
                .query(Integer.class)
                .single())
        .isOne();
    assertThat(
            db.sql(
                    """
                    SELECT count(*) FROM source_issue i JOIN project_source s USING(project_source_id)
                    WHERE s.source_id=? AND i.resolved_at IS NULL
                    """)
                .param(source)
                .query(Integer.class)
                .single())
        .isEqualTo(shared ? 2 : 1);
    var marked =
        db.sql(
                """
                SELECT project_source_id FROM job_project_result WHERE job_id=? AND error->>'code'=?
                """)
            .params(job, shared ? "PROJECT_SCHEMA_REVIEW_REQUIRED" : "SCHEMA_APPROVAL_REQUIRED")
            .query(UUID.class)
            .list();
    var names = new ArrayList<String>();
    for (int i = 0; i < targets.size(); i++) {
      if (marked.contains(targets.get(i).projectSourceId())) names.add(i == 0 ? "A" : "B");
    }
    assertThat(names).hasSize(marked.size());
    if (!review) assertThat(names).isEmpty();
    return Map.of(shared ? "navigationUpdated" : "activeChanged", changed, "review", names);
  }

  private void sample(
      ObjectNode row, JsonNode baseline, UUID job, UUID attempt, UUID analysis, boolean failed) {
    String link = baseline.get("project_source_id").stringValue();
    String project = baseline.get("project_id").stringValue();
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
    var ref =
        row.putObject("sample_ref").put("bucket", requests.fixture().bucket()).put("key", key);
    row.put("project_source_id", link)
        .put("status", failed ? "FAILED" : "SUCCEEDED")
        .put("validation_status", failed ? "FAILED" : "PASSED")
        .putNull("intermediate_ref")
        .putNull("error");
    var body =
        StorageExamples.samples()
            .getFirst()
            .put("project_id", project)
            .put("project_source_id", link)
            .put("analysis_id", analysis.toString())
            .put("job_id", job.toString())
            .put("attempt_id", attempt.toString());
    var field = (ObjectNode) body.get("samples").get(0).get("fields").get(0);
    String fieldId = baseline.get("schema").get("fields").get(0).get("field_id").stringValue();
    field.put("field_id", fieldId);
    if (failed) {
      var error =
          row.putObject("error")
              .put("code", "TYPE_CONVERSION_FAILED")
              .put("stage", "TYPE_CONVERSION")
              .put("message", "별도 프로젝트 분석이 필요합니다.");
      error
          .putObject("details")
          .put("reason", "PROJECT_SCHEMA_REVIEW_REQUIRED")
          .put("project_id", project)
          .put("field_id", fieldId)
          .put("observed_reason", "INVALID_NUMBER");
      field.put("status", "FAILED").putNull("value").putArray("raw_values");
      var observed = error.deepCopy();
      observed.putObject("details").put("reason", "INVALID_NUMBER");
      field.set("error", observed);
    } else {
      var value = baseline.get("latest_records").get(0).get("field_values").get(fieldId);
      field.set("value", value);
      field.putArray("raw_values").add(value);
    }
    doReturn(body).when(objects).read(ref, key);
  }

  private List<String> active(UUID source) {
    return requests
        .fixture()
        .db()
        .sql(
            """
            SELECT jsonb_build_array(a.navigation_revision,a.list_navigation_rules,
              s.project_source_id,s.connector_revision,f.selector,f.parser_code)::text
            FROM shared_source a JOIN project_source s USING(source_id)
            JOIN field_connector f ON f.project_source_id=s.project_source_id
              AND f.connector_revision=s.connector_revision
            WHERE a.source_id=? AND a.status='ACTIVE' AND s.status='ACTIVE'
            ORDER BY s.project_source_id
            """)
        .param(source)
        .query(String.class)
        .list();
  }

  private String state(UUID job) {
    return requests
        .fixture()
        .db()
        .sql("SELECT status FROM source_repair WHERE analysis_job_id=?")
        .param(job)
        .query(String.class)
        .single();
  }

  private static UUID id(JsonNode row, String field) {
    return UUID.fromString(row.get(field).stringValue());
  }
}
