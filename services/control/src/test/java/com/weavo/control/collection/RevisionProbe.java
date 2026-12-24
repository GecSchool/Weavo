package com.weavo.control.collection;

import static org.assertj.core.api.Assertions.assertThat;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.control.collection.application.RevisionStart;
import com.weavo.control.collection.application.RevisionWrites;
import com.weavo.testing.Messages;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 두 활성 출처와 승인 스냅샷을 인계받은 뒤 준비 결과가 확정될 때까지 v1을 유지한다. */
public record RevisionProbe(
    ManualCollectionProbe manual,
    CollectionResultProbe fixture,
    RevisionStart start,
    RevisionWrites writes) {

  public Object observe(JsonNode input) {
    return fixture
        .transactions()
        .execute(tx -> {
          tx.setRollbackOnly();
          var begin = approved(input.path("expectedConnector").asInt(3));
          var project = id(begin.get("payload"), "project_id");
          var change = id(begin, "parent_job_id");
          var runs = prepare(begin, change);
          var first = collect(runs.getFirst(), false);
          accept(completion(first, 5));
          assertThat(commands(change, "dataset.apply")).hasSize(1);
          assertThat(ready(change)).isFalse();
          boolean blocked = input.path("blocked").asBoolean(false);
          var second = collect(runs.getLast(), blocked);
          if (!blocked) {
            var counts = input.path("normalCounts");
            var prepared = input.path("prepared");
            int count =
                counts.isArray()
                    ? counts.get(1).intValue()
                    : prepared.isArray() && !prepared.get(1).booleanValue() ? -1 : 5;
            var event = completion(second, count);
            if (input.has("receivedConnector")) {
              ((ObjectNode) event.get("payload"))
                  .set("connector_revision", input.get("receivedConnector"));
              assertThat(writes.receive(event)).isEqualTo(Outcome.STALE);
              assertThat(
                      db().sql("SELECT accepted_event_id IS NULL FROM job WHERE job_id=?")
                          .param(id(second, "job_id"))
                          .query(Boolean.class)
                          .single())
                  .isTrue();
            } else accept(event);
          }
          var operations = commands(change, "dataset.apply");
          var replace =
              operations.stream()
                  .anyMatch(
                      c -> "REPLACE".equals(c.path("payload").path("operation").stringValue()));
          assertThat(replace).isFalse();
          boolean active = activeV1(project);
          assertThat(active).isTrue();
          if (input.has("type")) {
            assertThat(ready(change)).isTrue();
            assertThat(operations).hasSize(1);
            var request = runs.getFirst().get("payload");
            return Map.of(
                "collections", runs.size(),
                "reason", request.get("execution_reason").stringValue(),
                "secondsPerSource", request.get("max_duration_seconds").intValue(),
                "writeMode", first.get("payload").get("mode").stringValue());
          }
          assertThat(ready(change)).isFalse();
          if (input.has("receivedConnector")) {
            assertThat(operations).hasSize(1);
            return Map.of("replace", replace);
          }
          if (blocked) {
            var source = id(runs.getLast().get("payload"), "source_id");
            boolean repair =
                db().sql(
                        """
                        SELECT EXISTS(SELECT 1 FROM job WHERE source_id=? AND job_type='ANALYSIS')
                          OR EXISTS(SELECT 1 FROM source_repair WHERE source_id=?)
                        """)
                    .params(source, source)
                    .query(Boolean.class)
                    .single();
            return Map.of(
                "retryCollection",
                manual.collections(source) > 1,
                "repair",
                repair,
                "replace",
                replace);
          }
          assertThat(operations).hasSize(2);
          var end =
              operations.stream()
                  .map(c -> c.get("payload"))
                  .filter(p -> "END_CHANGE".equals(p.get("operation").stringValue()))
                  .findFirst()
                  .orElseThrow();
          assertThat(id(end, "change_job_id")).isEqualTo(change);
          assertThat(end.get("disposition").stringValue()).isEqualTo("ABANDONED");
          if (input.has("normalCounts"))
            return Map.of(
                "replace",
                replace,
                "oldApiVisible",
                active,
                "operation",
                end.get("operation").stringValue(),
                "disposition",
                end.get("disposition").stringValue());
          return Map.of("replace", replace, "oldApiVisible", active);
        });
  }

  /** 전환 테스트도 원래 준비 명령과 결과를 모두 거친 뒤 같은 트랜잭션에서 계속한다. */
  UUID prepareAll() {
    var begin = approved(3);
    var change = id(begin, "parent_job_id");
    for (var run : prepare(begin, change)) accept(completion(collect(run, false), 5));
    assertThat(ready(change)).isTrue();
    return change;
  }

  private List<ObjectNode> prepare(ObjectNode begin, UUID change) {
    var opened = Messages.resultFor(begin, "dataset-end-result");
    var data = (ObjectNode) opened.get("payload");
    data.set("project_id", begin.get("payload").get("project_id"));
    data.put("change_job_id", change.toString())
        .put("operation", "BEGIN_CHANGE")
        .put("change_state", "OPEN")
        .putNull("disposition")
        .putArray("committed_appends");
    assertThat(start.receive(opened)).isEqualTo(Outcome.ACCEPTED);
    assertThat(start.receive(opened)).isEqualTo(Outcome.DUPLICATE);
    var schemas = commands(change, "schema.prepare");
    assertThat(schemas).hasSize(1);
    var schema = schemas.getFirst();
    var request = schema.get("payload");
    assertThat(id(request, "change_job_id")).isEqualTo(change);
    assertThat(request.get("schema_version").intValue()).isEqualTo(2);
    assertThat(request.get("schema").get("fields").get(0).get("nullable").booleanValue()).isFalse();
    assertThat(commands(change, "collection.execute")).isEmpty();
    var prepared = Messages.resultFor(schema, "schema.prepared");
    var result = (ObjectNode) prepared.get("payload");
    result.put("change_job_id", change.toString()).set("project_id", request.get("project_id"));
    assertThat(start.receive(prepared)).isEqualTo(Outcome.STALE);
    assertThat(commands(change, "collection.execute")).isEmpty();
    result.put("schema_version", 2);
    prepared.put("event_id", UUID.randomUUID().toString());
    assertThat(start.receive(prepared)).isEqualTo(Outcome.ACCEPTED);
    assertThat(start.receive(prepared)).isEqualTo(Outcome.DUPLICATE);
    var runs = commands(change, "collection.execute");
    assertThat(runs).hasSize(2);
    assertThat(runs.stream().map(run -> id(run.get("payload"), "source_id")).distinct().count())
        .isEqualTo(2);
    for (var run : runs) {
      var payload = run.get("payload");
      assertThat(payload.get("execution_reason").stringValue()).isEqualTo("REVISION");
      assertThat(payload.get("max_duration_seconds").intValue()).isEqualTo(300);
      assertThat(payload.get("projects").size()).isOne();
      var row = payload.get("projects").get(0);
      assertThat(row.get("collection_mode").stringValue()).isEqualTo("FULL");
      assertThat(row.get("latest_records").isEmpty()).isTrue();
      assertThat(row.get("schema_version").intValue()).isEqualTo(2);
      assertThat(row.get("connector_revision").intValue()).isEqualTo(3);
      assertThat(row.get("field_connectors").get(0).get("selector").stringValue())
          .isEqualTo(".approved-title");
      assertThat(
              db().sql("SELECT worker_queue FROM outbox WHERE job_id=?")
                  .param(id(run, "job_id"))
                  .query(String.class)
                  .single())
          .isEqualTo("priority");
    }
    return runs;
  }

  private ObjectNode collect(ObjectNode command, boolean blocked) {
    var event = fixture.completed(command, fixture.json().createObjectNode());
    var payload = (ObjectNode) event.get("payload");
    var request = command.get("payload");
    for (var key : List.of("source_id", "navigation_revision")) payload.set(key, request.get(key));
    var row = (ObjectNode) payload.get("project_results").get(0);
    for (var key :
        List.of("project_id", "project_source_id", "schema_version", "connector_revision"))
      row.set(key, request.get("projects").get(0).get(key));
    if (blocked) {
      payload
          .put("status", "FAILED")
          .put("stop_reason", "ACCESS_BLOCKED")
          .putNull("snapshot_ref")
          .putNull("list_item_count");
      var error =
          payload
              .putObject("error")
              .put("code", "ACCESS_BLOCKED")
              .put("stage", "LIST_ACCESS")
              .put("message", "접근이 차단됐습니다.")
              .put("retryable", false);
      error.putObject("details");
      row.put("status", "FAILED")
          .put("can_ingest", false)
          .putNull("normal_extracted_record_count")
          .set("error", error);
    } else payload.put("stop_reason", "END_OF_LIST");
    var job = id(command, "job_id");
    assertThat(fixture.leases().claim("COLLECTION", job, id(payload, "attempt_id")).status())
        .isEqualTo("ACQUIRED");
    assertThat(fixture.results().receive(event)).isEqualTo(Outcome.ACCEPTED);
    assertThat(fixture.results().receive(event)).isEqualTo(Outcome.DUPLICATE);
    var children = commands(job, "ingestion.execute");
    if (blocked) {
      assertThat(children).isEmpty();
      return null;
    }
    assertThat(children).hasSize(1);
    var child = children.getFirst();
    var prepare = child.get("payload");
    assertThat(prepare.get("mode").stringValue()).isEqualTo("PREPARE");
    assertThat(prepare.get("change_job_id")).isEqualTo(command.get("parent_job_id"));
    assertThat(prepare.get("snapshot_ref")).isEqualTo(payload.get("snapshot_ref"));
    for (var key :
        List.of("project_id", "project_source_id", "schema_version", "connector_revision"))
      assertThat(prepare.get(key)).isEqualTo(row.get(key));
    return child;
  }

  private static ObjectNode completion(ObjectNode command, int normal) {
    var event =
        Messages.resultFor(command, normal > 0 ? "ingestion.completed" : "ingestion-failed");
    var result = (ObjectNode) event.get("payload");
    for (var key :
        List.of(
            "project_id",
            "project_source_id",
            "source_id",
            "schema_version",
            "connector_revision",
            "change_job_id",
            "mode")) result.set(key, command.get("payload").get(key));
    result.putNull("dataset_revision");
    if (normal >= 0) result.put("normal_extracted_record_count", normal);
    if (normal == 0) {
      result
          .putObject("error")
          .put("code", "EMPTY_EXTRACTION")
          .put("stage", "FIELD_VALIDATION")
          .put("message", "정상 추출 건수가 0건입니다.")
          .put("retryable", false)
          .putObject("details")
          .put("normal_extracted_record_count", 0)
          .put("null_skipped_record_count", 0);
    }
    return event;
  }

  private void accept(ObjectNode event) {
    assertThat(writes.receive(event)).isEqualTo(Outcome.ACCEPTED);
    assertThat(writes.receive(event)).isEqualTo(Outcome.DUPLICATE);
  }

  private boolean ready(UUID change) {
    return db().sql(
            "SELECT EXISTS(SELECT 1 FROM revision_preparation WHERE change_job_id=? AND status='READY')")
        .param(change)
        .query(Boolean.class)
        .single();
  }

  // Control에서 확인할 수 있는 공개 상태는 기존 활성 커넥터와 REPLACE 미발행이다.
  boolean activeV1(UUID project) {
    return db().sql(
            """
            SELECT count(*)=2 FROM project_source s JOIN field_connector c USING(project_source_id)
            WHERE s.project_id=? AND s.status='ACTIVE' AND s.connector_revision=2
              AND c.schema_version=1 AND c.connector_revision=s.connector_revision AND c.selector='.notice-title'
            """)
        .param(project)
        .query(Boolean.class)
        .single();
  }

  List<ObjectNode> commands(UUID parent, String type) {
    return db().sql(
            """
            SELECT o.payload::text FROM job j JOIN outbox o USING(job_id)
            WHERE j.parent_job_id=? AND o.message_type=? ORDER BY j.job_id
            """)
        .params(parent, type)
        .query((r, n) -> (ObjectNode) fixture.json().readTree(r.getString(1)))
        .list();
  }

  private ObjectNode approved(int revision) {
    var project = manual.project(UUID.randomUUID());
    var analysis = UUID.randomUUID();
    var change = UUID.randomUUID();
    var begin =
        Messages.example("dataset-begin-change", Instant.now())
            .put("parent_job_id", change.toString());
    var request = (ObjectNode) begin.get("payload");
    request
        .put("project_id", project.toString())
        .put("change_job_id", change.toString())
        .put("change_type", "SCHEMA_REVISION")
        .put("expected_schema_version", 1)
        .put("target_schema_version", 2);
    request.putArray("add_project_source_ids");
    request.putArray("delete_project_source_ids");
    var targets = request.putArray("target_project_source_ids");
    var pending = request.putArray("target_connector_revisions");
    var candidate = fixture.json().createObjectNode();
    var schema = Messages.example("schema.prepare").get("payload").get("schema");
    ((ObjectNode) schema.get("fields").get(0)).put("nullable", false);
    candidate.set("schema", schema);
    candidate.putArray("excluded_project_source_ids");
    candidate.putArray("candidate_mappings");
    var configs = candidate.putArray("source_configs");
    var samples = fixture.json().createArrayNode();
    var job = UUID.randomUUID();
    var attempt = UUID.randomUUID();
    for (int i = 0; i < 2; i++) {
      var example = Messages.example("collection.execute").get("payload");
      var navigation = (ObjectNode) example.get("navigation");
      navigation.put("list_url", "https://school.example/notices/" + i);
      var link = manual.connect(project, manual.source(example), example).toString();
      targets.add(link);
      pending
          .addObject()
          .put("project_source_id", link)
          .put("schema_version", 2)
          .put("connector_revision", revision);
      var config =
          configs.addObject().put("project_source_id", link).put("connector_revision", revision);
      config.set("navigation", navigation);
      var connectors = example.get("projects").get(0).get("field_connectors");
      ((ObjectNode) connectors.get(0)).put("selector", ".approved-title");
      config.set("field_connectors", connectors);
      samples
          .addObject()
          .put("project_source_id", link)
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
    }
    db().sql(
            """
            INSERT INTO analysis(analysis_id,project_id,mode,current_revision,candidate_settings,status)
            VALUES(?,?,'SCHEMA_REVISION',1,CAST(? AS jsonb),'APPROVED')
            """)
        .params(analysis, project, candidate.toString())
        .update();
    db().sql(
            """
            INSERT INTO job(job_id,project_id,analysis_id,job_type,status,started_at)
            VALUES(?,?,?,'CHANGE','RUNNING',clock_timestamp())
            """)
        .params(change, project, analysis)
        .update();
    db().sql(
            """
            UPDATE project SET current_analysis_id=?,current_job_id=?,status='APPLYING' WHERE project_id=?
            """)
        .params(analysis, change, project)
        .update();
    db().sql(
            """
            INSERT INTO approved_change(change_job_id,project_id,analysis_id,candidate_revision,candidate_settings,approved_samples)
            VALUES(?,?,?,1,CAST(? AS jsonb),CAST(? AS jsonb))
            """)
        .params(change, project, analysis, candidate.toString(), samples.toString())
        .update();
    var child = id(begin, "job_id");
    db().sql(
            """
            INSERT INTO job(job_id,parent_job_id,project_id,analysis_id,job_type,status)
            VALUES(?,?,?,?,'DATASET_APPLY','QUEUED')
            """)
        .params(child, change, project, analysis)
        .update();
    db().sql(
            """
            INSERT INTO outbox(event_id,job_id,message_type,payload,worker_queue)
            VALUES(?,?,'dataset.apply',CAST(? AS jsonb),'ingestion')
            """)
        .params(UUID.randomUUID(), child, begin.toString())
        .update();
    return begin;
  }

  private JdbcClient db() {
    return fixture.db();
  }

  private static UUID id(JsonNode node, String key) {
    return UUID.fromString(node.get(key).stringValue());
  }
}
