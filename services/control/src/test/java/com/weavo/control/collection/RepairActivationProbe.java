package com.weavo.control.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.control.collection.application.ConnectorSync;
import com.weavo.control.collection.application.RepairActivation;
import com.weavo.control.collection.domain.LatestRecordCoverage.Target;
import com.weavo.control.collection.infrastructure.CollectionInputs.Input;
import com.weavo.testing.Messages;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 검증된 복구 후보부터 규칙 활성화, 재수집, 마지막 적재 결과까지 같은 원장으로 확인한다. */
public record RepairActivationProbe(
    RepairResultProbe verified, RepairActivation activation, ConnectorSync sync) {
  public Object observe(JsonNode input) {
    boolean shared = input.has("allMatched");
    return verified.withVerified(
        shared, (source, targets) -> activate(input, shared, source, targets));
  }

  private Object activate(JsonNode input, boolean shared, UUID source, List<Target> targets) {
    var manual = verified.requests().manual();
    var example = Messages.example("collection.execute").get("payload");
    var template = example.get("projects").get(0);
    var affected = shared ? targets : List.of(targets.getFirst());
    var latest = new HashMap<UUID, Input>();
    for (var target : affected)
      latest.put(
          target.projectSourceId(),
          new Input(1, template.get("schema"), template.get("latest_records")));
    // 복구 분석에는 한 건만 사용했다. 재수집은 새로 조회한 세 건을 기준으로 삼아야 한다.
    doReturn(latest).when(manual.inputs()).load(eq(source), anyList());
    var originalNavigation = example.get("navigation_revision").intValue();
    var originalConnector = template.get("connector_revision").intValue();
    var first = targets.getFirst();
    assertThat(activation.dispatch(source)).isTrue();
    if (!shared) {
      assertThat(state(source)).isEqualTo("SYNCING");
      var change = command(source, "dataset.apply", "ingestion");
      var request = change.get("payload");
      assertThat(id(request, "project_id")).isEqualTo(first.projectId());
      assertThat(id(request, "project_source_id")).isEqualTo(first.projectSourceId());
      assertThat(request.get("guard_scope").stringValue()).isEqualTo("ACTIVE");
      assertThat(request.get("change_job_id").isNull()).isTrue();
      assertThat(request.get("schema_version").intValue()).isOne();
      assertThat(request.get("expected_connector_revision").intValue())
          .isEqualTo(originalConnector);
      assertThat(request.get("connector_revision").intValue()).isEqualTo(originalConnector + 1);
      var operation = request.get("operation").stringValue();
      assertThat(operation).isEqualTo("SET_CONNECTOR_REVISION");
      var event = Messages.resultFor(change, "dataset-set-connector-active-result");
      var result = (ObjectNode) event.get("payload");
      for (var key :
          List.of("project_id", "project_source_id", "schema_version", "connector_revision"))
        result.set(key, request.get(key));
      var old = event.deepCopy().put("event_id", UUID.randomUUID().toString());
      ((ObjectNode) old.get("payload")).put("connector_revision", originalConnector);
      assertThat(sync.receive(old)).isEqualTo(Outcome.STALE);
      assertThat(state(source)).isEqualTo("SYNCING");
      assertThat(activation.dispatch(source)).isFalse();
      assertThat(manual.collections(source)).isOne();
      assertThat(connector(first)).isEqualTo(originalConnector);
      if (input.has("synced") && !input.get("synced").booleanValue())
        return Map.of(
            "operation",
            operation,
            "recollect",
            manual.collections(source) > 1,
            "activeChanged",
            connector(first) != originalConnector);
      assertThat(sync.receive(event)).isEqualTo(Outcome.ACCEPTED);
      assertThat(sync.receive(event)).isEqualTo(Outcome.DUPLICATE);
      assertThat(state(source)).isEqualTo("SYNCED");
      assertThat(connector(first)).isEqualTo(originalConnector + 1);
      assertThat(manual.collections(source)).isOne();
      assertThat(activation.dispatch(source)).isTrue();
    }
    assertThat(state(source)).isEqualTo("COLLECTING");
    assertThat(activation.dispatch(source)).isFalse();
    assertThat(manual.collections(source)).isEqualTo(2);
    assertThat(connector(targets.get(1))).isEqualTo(originalConnector);
    var navigation =
        db().sql("SELECT navigation_revision FROM shared_source WHERE source_id=?")
            .param(source)
            .query(Integer.class)
            .single();
    assertThat(navigation).isEqualTo(originalNavigation + (shared ? 1 : 0));
    var command = command(source, "collection.execute", "priority");
    var payload = command.get("payload");
    assertThat(command.path("parent_job_id").isNull()).isTrue();
    assertThat(id(payload, "source_id")).isEqualTo(source);
    assertThat(payload.get("execution_reason").stringValue()).isEqualTo("RECOVERY");
    assertThat(payload.get("max_duration_seconds").intValue()).isEqualTo(60);
    assertThat(payload.get("navigation_revision").intValue()).isEqualTo(navigation);
    if (shared)
      assertThat(payload.get("navigation").get("pagination").get("selector").stringValue())
          .isEqualTo(".next-page");
    else assertThat(payload.get("navigation")).isEqualTo(example.get("navigation"));
    var projects = payload.get("projects");
    assertThat(projects.valueStream().map(row -> id(row, "project_source_id")).toList())
        .containsExactlyInAnyOrderElementsOf(
            affected.stream().map(Target::projectSourceId).toList());
    for (var row : projects) {
      assertThat(row.get("collection_mode").stringValue()).isEqualTo("INCREMENTAL");
      assertThat(row.get("latest_records")).isEqualTo(template.get("latest_records"));
      assertThat(row.get("connector_revision").intValue())
          .isEqualTo(originalConnector + (shared ? 0 : 1));
      if (!shared)
        assertThat(row.get("field_connectors").get(0).get("selector").stringValue())
            .isEqualTo(".new-title");
    }
    collect(command);
    var resolved = unresolved(source) == 0;
    assertThat(unresolved(source)).isEqualTo(affected.size());
    append(source, id(command, "job_id"), affected.size());
    boolean recollected = manual.collections(source) == 2;
    if (shared)
      return Map.of(
          "navigationUpdated", navigation != originalNavigation,
          "recollect", recollected,
          "resolved", resolved);
    return Map.of("activeChanged", connector(first) != originalConnector, "recollect", recollected);
  }

  private void collect(ObjectNode command) {
    var fixture = verified.requests().fixture();
    var request = command.get("payload");
    var projects = request.get("projects");
    var input = fixture.json().createObjectNode();
    var eligible = input.putArray("canIngest");
    for (var ignored : projects) eligible.add(true);
    var event = fixture.completed(command, input);
    var result = (ObjectNode) event.get("payload");
    for (var key : List.of("source_id", "navigation_revision")) result.set(key, request.get(key));
    for (int i = 0; i < projects.size(); i++) {
      var row = (ObjectNode) result.get("project_results").get(i);
      for (var key :
          List.of("project_id", "project_source_id", "schema_version", "connector_revision"))
        row.set(key, projects.get(i).get(key));
    }
    assertThat(
            fixture
                .leases()
                .claim("COLLECTION", id(command, "job_id"), id(result, "attempt_id"))
                .status())
        .isEqualTo("ACQUIRED");
    assertThat(fixture.results().receive(event)).isEqualTo(Outcome.ACCEPTED);
    assertThat(fixture.results().receive(event)).isEqualTo(Outcome.DUPLICATE);
  }

  private void append(UUID source, UUID collection, int count) {
    var appends = verified.requests().appends();
    var commands =
        db().sql(
                """
                SELECT o.payload::text FROM job j JOIN outbox o USING(job_id)
                WHERE j.parent_job_id=? AND o.message_type='ingestion.execute'
                """)
            .param(collection)
            .query((r, n) -> read(r.getString(1)))
            .list();
    assertThat(commands).hasSize(count);
    for (var command : commands) {
      assertThat(state(source)).isEqualTo("COLLECTING");
      var request = command.get("payload");
      assertThat(request.get("mode").stringValue()).isEqualTo("APPEND");
      assertThat(request.get("change_job_id").isNull()).isTrue();
      var event = Messages.resultFor(command, "ingestion.completed");
      var payload = (ObjectNode) event.get("payload");
      for (var key :
          List.of(
              "project_id",
              "project_source_id",
              "schema_version",
              "connector_revision",
              "source_id")) payload.set(key, request.get(key));
      assertThat(appends.receive(event)).isEqualTo(Outcome.ACCEPTED);
      assertThat(appends.receive(event)).isEqualTo(Outcome.DUPLICATE);
    }
    assertThat(state(source)).isEqualTo("RESOLVED");
    assertThat(unresolved(source)).isZero();
    assertThat(activation.dispatch(source)).isFalse();
  }

  private ObjectNode command(UUID source, String message, String queue) {
    return db().sql(
            """
            SELECT o.payload::text FROM source_repair r JOIN outbox o
              ON o.job_id=CASE WHEN r.status='SYNCING' THEN r.sync_job_id ELSE r.recovery_job_id END
            JOIN job j ON j.job_id=o.job_id
            WHERE r.source_id=? AND o.message_type=? AND o.worker_queue=?
              AND ((o.message_type='dataset.apply' AND j.parent_job_id=r.analysis_job_id)
                OR (o.message_type='collection.execute' AND j.parent_job_id IS NULL))
            """)
        .params(source, message, queue)
        .query((r, n) -> read(r.getString(1)))
        .single();
  }

  private String state(UUID source) {
    return db().sql("SELECT status FROM source_repair WHERE source_id=?")
        .param(source)
        .query(String.class)
        .single();
  }

  private int connector(Target target) {
    return db().sql("SELECT connector_revision FROM project_source WHERE project_source_id=?")
        .param(target.projectSourceId())
        .query(Integer.class)
        .single();
  }

  private int unresolved(UUID source) {
    return db().sql(
            """
            SELECT count(*) FROM source_issue i JOIN project_source s USING(project_source_id)
            WHERE s.source_id=? AND i.resolved_at IS NULL
            """)
        .param(source)
        .query(Integer.class)
        .single();
  }

  private JdbcClient db() {
    return verified.requests().fixture().db();
  }

  private ObjectNode read(String body) {
    return (ObjectNode) verified.requests().fixture().json().readTree(body);
  }

  private static UUID id(JsonNode row, String key) {
    return UUID.fromString(row.get(key).stringValue());
  }
}
