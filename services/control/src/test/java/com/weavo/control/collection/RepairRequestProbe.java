package com.weavo.control.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.control.collection.application.AppendResults;
import com.weavo.control.collection.application.IssueObservations;
import com.weavo.control.collection.application.ManualRequests;
import com.weavo.control.collection.application.RepairRequests;
import com.weavo.control.collection.domain.LatestRecordCoverage.Target;
import com.weavo.control.collection.infrastructure.CollectionInputs.Input;
import com.weavo.testing.Messages;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 실제 수집과 적재를 거친 다음 공개 연결의 복구 명령과 검증 기준을 확인한다. */
public record RepairRequestProbe(
    ManualCollectionProbe manual,
    ManualRequests requests,
    CollectionResultProbe fixture,
    IssueObservations issues,
    AppendResults appends,
    RepairRequests repairs) {
  public Object observe(JsonNode input) {
    return exercise(input, null);
  }

  Object withAnalysis(boolean shared, BiFunction<ObjectNode, List<Target>, Object> afterDispatch) {
    var input = fixture.json().createObjectNode();
    if (shared) {
      input.putArray("affected").add("A").add("B");
      input.putArray("latest").add(1).add(1);
      input.putArray("approvedSample").add(false).add(false);
    } else input.put("partialIngested", true);
    return exercise(input, afterDispatch);
  }

  private Object exercise(
      JsonNode input, BiFunction<ObjectNode, List<Target>, Object> afterDispatch) {
    return fixture
        .transactions()
        .execute(tx -> {
          tx.setRollbackOnly();
          return dispatch(input, afterDispatch);
        });
  }

  private Object dispatch(
      JsonNode input, BiFunction<ObjectNode, List<Target>, Object> afterDispatch) {
    boolean shared = !input.has("partialIngested");
    var example = Messages.example("collection.execute").get("payload");
    var source = manual.source(example);
    var owner = UUID.randomUUID();
    var targets = new ArrayList<Target>();
    var original = new HashMap<UUID, Input>();
    var latest = new HashMap<UUID, Input>();
    var template = example.get("projects").get(0);
    var schema = template.get("schema");
    JsonNode sample = null;
    for (int i = 0; i < (shared ? input.get("latest").size() : 1); i++) {
      var project = manual.project(i == 0 ? owner : UUID.randomUUID());
      var link = manual.connect(project, source, example);
      var target = new Target(project, link);
      targets.add(target);
      original.put(link, new Input(1, schema, template.get("latest_records")));
      var records = fixture.json().createArrayNode();
      int count = shared ? input.get("latest").get(i).intValue() : 1;
      for (int j = 0; j < count; j++) records.add(template.get("latest_records").get(j));
      latest.put(link, new Input(1, schema, records));
      if (shared && input.get("approvedSample").get(i).booleanValue())
        sample = approve(target, example);
    }
    var first = targets.getFirst();
    doReturn(original).when(manual.inputs()).load(eq(source), anyList());
    assertThat(requests.request(owner, first.projectId(), first.projectSourceId()))
        .isInstanceOf(ManualRequests.Accepted.class);
    assertThat(manual.dispatch().dispatch(source)).isTrue();
    clearInvocations(manual.inputs());
    var command = commands(source, "collection.execute").getFirst();
    var collection = id(command, "job_id");
    fail(command, shared);
    if (!shared) {
      assertThat(repairs.dispatch(source)).isFalse();
      verifyNoInteractions(manual.inputs());
      var pending = commands(source, "analysis.execute");
      assertThat(pending).isEmpty();
      if (!input.get("partialIngested").booleanValue()) return Map.of("outbox", pending);
      var append = commands(source, "ingestion.execute").getFirst();
      var done = Messages.resultFor(append, "ingestion.completed");
      var result = (ObjectNode) done.get("payload");
      for (var key : List.of("source_id", "project_id", "project_source_id"))
        result.set(key, append.get("payload").get(key));
      assertThat(appends.receive(done)).isEqualTo(Outcome.ACCEPTED);
      // 같은 출처의 다른 활성 프로젝트가 있어도 복구 대상은 오류가 난 연결 하나다.
      if (afterDispatch != null) {
        var other = manual.project(UUID.randomUUID());
        targets.add(new Target(other, manual.connect(other, source, example)));
      }
    }
    doThrow(new IllegalStateException("latest unavailable"))
        .doReturn(latest)
        .when(manual.inputs())
        .load(eq(source), anyList());
    assertThat(repairs.dispatch(source)).isFalse();
    assertThat(commands(source, "analysis.execute")).isEmpty();
    assertThat(review(source)).isFalse();
    clearInvocations(manual.inputs());
    boolean sent = repairs.dispatch(source);
    verify(manual.inputs()).load(eq(source), anyList());
    assertThat(repairs.dispatch(source)).isFalse();
    var outgoing = commands(source, "analysis.execute");
    if (shared && !input.has("affected")) {
      assertThat(outgoing).isEmpty();
      assertThat(sent).isFalse();
      return Map.of("automaticSuccess", sent, "reviewRequired", review(source));
    }

    assertThat(sent).isTrue();
    assertThat(outgoing).hasSize(1);
    var analysis = outgoing.getFirst();
    assertThat(
            fixture
                .db()
                .sql(
                    """
                    SELECT count(*) FROM source_repair WHERE source_id=? AND collection_job_id=?
                    AND source_job_id=? AND status='ANALYZING' AND analysis_job_id=?
                    AND project_source_id IS NOT DISTINCT FROM CAST(? AS uuid)
                    """)
                .params(
                    source,
                    collection,
                    collection,
                    id(analysis, "job_id"),
                    shared ? null : first.projectSourceId())
                .query(Integer.class)
                .single())
        .isOne();
    if (afterDispatch != null) return afterDispatch.apply(analysis, targets);
    var payload = analysis.get("payload");
    var context = payload.get("failure_context");
    assertThat(id(context, "source_job_id")).isEqualTo(collection);
    assertThat(id(context, "source_id")).isEqualTo(source);
    assertThat(context.get("scope").stringValue()).isEqualTo(shared ? "SOURCE" : "PROJECT_SOURCE");
    var candidate = payload.get("current_candidate");
    var configs = candidate.get("source_configs");
    var baselines = payload.get("recovery_baselines");
    assertThat(configs.size()).isEqualTo(targets.size());
    assertThat(baselines.size()).isEqualTo(targets.size());
    var names = new ArrayList<String>();
    int samples = 0;
    for (var target : targets) {
      var row = forLink(baselines, target);
      var config = forLink(configs, target);
      assertThat(id(row, "project_id")).isEqualTo(target.projectId());
      assertThat(row.get("schema")).isEqualTo(schema);
      assertThat(config.get("navigation")).isEqualTo(example.get("navigation"));
      assertThat(config.get("connector_revision")).isEqualTo(row.get("connector_revision"));
      assertThat(row.get("field_connectors")).isEqualTo(template.get("field_connectors"));
      var expected = latest.get(target.projectSourceId()).latest();
      assertThat(row.get("latest_records")).isEqualTo(expected);
      if (expected.isEmpty()) {
        assertThat(row.get("approved_sample_ref")).isEqualTo(sample);
        samples++;
      } else assertThat(row.get("approved_sample_ref").isNull()).isTrue();
      names.add(target.equals(first) ? "A" : "B");
    }
    var purpose = payload.get("purpose").stringValue();
    if (shared) {
      assertThat(payload.get("project_id").isNull()).isTrue();
      assertThat(candidate.get("schema").isNull()).isTrue();
      return Map.of("purpose", purpose, "targets", names, "sampleReads", samples);
    }
    assertThat(id(payload, "project_id")).isEqualTo(first.projectId());
    assertThat(id(context, "project_source_id")).isEqualTo(first.projectSourceId());
    assertThat(context.get("field_ids").get(0))
        .isEqualTo(schema.get("fields").get(0).get("field_id"));
    assertThat(candidate.get("schema")).isEqualTo(schema);
    return Map.of(
        "purpose",
        purpose,
        "targets",
        baselines.size(),
        "latestAfterIngest",
        baselines
            .get(0)
            .get("latest_records")
            .equals(latest.get(first.projectSourceId()).latest()));
  }

  private static JsonNode forLink(JsonNode rows, Target target) {
    return rows.valueStream()
        .filter(r -> target.projectSourceId().equals(id(r, "project_source_id")))
        .findFirst()
        .orElseThrow();
  }

  private boolean review(UUID source) {
    return fixture
        .db()
        .sql(
            """
            SELECT EXISTS(SELECT 1 FROM source_repair WHERE source_id=? AND status='NEEDS_REVIEW'
              AND analysis_job_id IS NULL)
            """)
        .param(source)
        .query(Boolean.class)
        .single();
  }

  private List<ObjectNode> commands(UUID source, String type) {
    return fixture
        .db()
        .sql(
            """
            SELECT o.payload::text FROM outbox o JOIN job j USING(job_id)
            WHERE j.source_id=? AND o.message_type=?
            """)
        .params(source, type)
        .query((r, n) -> (ObjectNode) fixture.json().readTree(r.getString(1)))
        .list();
  }

  private static UUID id(JsonNode node, String name) {
    return UUID.fromString(node.get(name).stringValue());
  }

  private void fail(ObjectNode command, boolean shared) {
    var request = command.get("payload");
    var projects = request.get("projects");
    var input = fixture.json().createObjectNode();
    var eligible = input.putArray("canIngest");
    for (var ignored : projects) eligible.add(true);
    var completion = fixture.completed(command, input);
    var payload = (ObjectNode) completion.get("payload");
    assertThat(
            fixture
                .leases()
                .claim("COLLECTION", id(command, "job_id"), id(payload, "attempt_id"))
                .status())
        .isEqualTo("ACQUIRED");
    var notice = Messages.resultFor(command, "job.issue.detected");
    var report = (ObjectNode) notice.get("payload");
    report.set("attempt_id", payload.get("attempt_id"));
    report.put("scope", shared ? "SOURCE" : "PROJECT_SOURCE");
    for (var name : List.of("source_id", "navigation_revision")) {
      report.set(name, request.get(name));
      payload.set(name, request.get(name));
    }
    var fields = report.putArray("field_ids");
    for (var name :
        List.of("project_id", "project_source_id", "schema_version", "connector_revision")) {
      if (shared) report.putNull(name);
      else report.set(name, projects.get(0).get(name));
    }
    if (!shared) fields.add(projects.get(0).get("schema").get("fields").get(0).get("field_id"));
    var error =
        report
            .putObject("error")
            .put("code", shared ? "NAVIGATION_FAILED" : "FIELD_EXTRACTION_FAILED")
            .put("stage", shared ? "LIST_NAVIGATION" : "CRAWLER_EXTRACTION")
            .put("message", "수집 중 규칙 오류");
    error.putObject("details");
    assertThat(issues.receive(notice)).isEqualTo(Outcome.ACCEPTED);
    assertThat(issues.receive(notice)).isEqualTo(Outcome.DUPLICATE);
    payload
        .put("status", shared ? "FAILED" : "PARTIAL")
        .put("stop_reason", shared ? "NAVIGATION_FAILED" : "END_OF_LIST");
    if (shared) {
      payload.putNull("snapshot_ref");
      payload.set("error", error);
    }
    for (int i = 0; i < projects.size(); i++) {
      var row = (ObjectNode) payload.get("project_results").get(i);
      row.set("project_id", projects.get(i).get("project_id"));
      row.set("project_source_id", projects.get(i).get("project_source_id"));
      row.put("status", shared ? "FAILED" : "PARTIAL").put("can_ingest", !shared);
      if (shared) row.putNull("normal_extracted_record_count");
      row.set("error", error);
    }
    assertThat(fixture.results().receive(completion)).isEqualTo(Outcome.ACCEPTED);
    assertThat(fixture.results().receive(completion)).isEqualTo(Outcome.DUPLICATE);
  }

  private JsonNode approve(Target target, JsonNode example) {
    var project = target.projectId();
    var link = target.projectSourceId();
    var analysis = UUID.randomUUID();
    var change = UUID.randomUUID();
    var job = UUID.randomUUID();
    var attempt = UUID.randomUUID();
    var row = example.get("projects").get(0);
    var candidate = fixture.json().createObjectNode();
    candidate.set("schema", row.get("schema"));
    var config =
        candidate.putArray("source_configs").addObject().put("project_source_id", link.toString());
    config.set("navigation", example.get("navigation"));
    config.set("connector_revision", row.get("connector_revision"));
    config.set("field_connectors", row.get("field_connectors"));
    candidate.putArray("excluded_project_source_ids");
    candidate.putArray("candidate_mappings");
    var samples = fixture.json().createArrayNode();
    var ref =
        samples
            .addObject()
            .put("project_source_id", link.toString())
            .put("sample_revision", 1)
            .put("job_id", job.toString())
            .put("attempt_id", attempt.toString())
            .putObject("sample_ref")
            .put("bucket", fixture.bucket())
            .put(
                "key",
                "analysis/"
                    + analysis
                    + "/revisions/1/"
                    + link
                    + "/"
                    + job
                    + "/"
                    + attempt
                    + "/sample.json");
    var db = fixture.db();
    db.sql(
            """
            INSERT INTO analysis(analysis_id,project_id,mode,current_revision,candidate_settings,status)
            VALUES(?,?,'INITIAL',1,CAST(? AS jsonb),'APPROVED')
            """)
        .params(analysis, project, candidate.toString())
        .update();
    db.sql(
            """
            INSERT INTO job(job_id,project_id,analysis_id,job_type,status,completed_at)
            VALUES(?,?,?,'CHANGE','SUCCEEDED',clock_timestamp())
            """)
        .params(change, project, analysis)
        .update();
    db.sql(
            """
            INSERT INTO approved_change(change_job_id,project_id,analysis_id,candidate_revision,
              candidate_settings,approved_samples,end_confirmed_at)
            VALUES(?,?,?,1,CAST(? AS jsonb),CAST(? AS jsonb),clock_timestamp())
            """)
        .params(change, project, analysis, candidate.toString(), samples.toString())
        .update();
    return ref;
  }
}
