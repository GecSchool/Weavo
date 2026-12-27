package com.weavo.control.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.weavo.control.analysis.application.CandidateApproval;
import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.control.collection.application.InitialChangeResults;
import com.weavo.control.collection.infrastructure.CollectionInputs;
import com.weavo.control.job.infrastructure.OutboxPublisher;
import com.weavo.control.job.infrastructure.WorkerCommandSender;
import com.weavo.testing.Messages;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** 승인된 변경의 실제 Outbox 명령에 Ingestion 결과를 연결한다. */
public record InitialCollectionProbe(
    JdbcClient db,
    ObjectMapper json,
    TransactionTemplate transactions,
    CandidateApproval approval,
    InitialChangeResults results,
    String bucket) {

  public Object observe(JsonNode input) {
    return transactions.execute(tx -> {
      tx.setRollbackOnly();
      return exercise(input);
    });
  }

  /** 상위 테스트의 트랜잭션 안에서 최초 수집 발행까지 진행하고 승인 연결을 돌려준다. */
  UUID startConnection() {
    exercise(json.createObjectNode().put("sources", 1));
    return id(
        Messages.example("analysis.completed").path("payload").get("source_results").get(0),
        "project_source_id");
  }

  private Object exercise(JsonNode input) {
    int sources = input.path("sources").asInt(1);
    var change = approve(sources);
    var begin = commands(change, "dataset.apply").getFirst();
    assertThat(begin.path("payload").path("operation").stringValue()).isEqualTo("BEGIN_CHANGE");
    var opened = Messages.resultFor(begin, "dataset-end-result");
    var data = (ObjectNode) opened.get("payload");
    data.put("change_job_id", change.toString())
        .put("operation", "BEGIN_CHANGE")
        .put("change_state", "OPEN")
        .putNull("disposition")
        .putNull("dataset_revision")
        .putArray("committed_appends");
    var closed = opened.deepCopy().put("event_id", UUID.randomUUID().toString());
    ((ObjectNode) closed.get("payload")).put("change_state", "CLOSED");
    assertThat(results.receive(closed)).isNotEqualTo(Outcome.ACCEPTED);
    assertThat(commands(change, "schema.prepare")).isEmpty();
    deliver(opened, "SUCCEEDED");

    var prepared = commands(change, "schema.prepare");
    assertThat(prepared).hasSize(1);
    var command = prepared.getFirst();
    assertThat(command.path("parent_job_id").stringValue()).isEqualTo(change.toString());
    var expected = (ObjectNode) Messages.example("schema.prepare").get("payload");
    expected.put("change_job_id", change.toString());
    assertThat(command.get("payload")).isEqualTo(expected);
    assertThat(commands(change, "collection.execute")).isEmpty();
    if (input.has("open")) {
      return Map.of("outbox", types(prepared), "public", published(change));
    }

    var event = Messages.resultFor(command, input.path("message").asString("schema.prepared"));
    var payload = (ObjectNode) event.get("payload");
    payload.put("change_job_id", change.toString());
    if (input.has("preparedQuery")) {
      return checkPreparation(change, command, event, input.get("preparedQuery").booleanValue());
    }
    var wrongVersion = event.deepCopy().put("event_id", UUID.randomUUID().toString());
    ((ObjectNode) wrongVersion.get("payload")).put("schema_version", 2);
    assertThat(results.receive(wrongVersion)).isEqualTo(Outcome.STALE);
    assertThat(commands(change, "collection.execute")).isEmpty();
    boolean success = input.path("prepared").asBoolean(true);
    if (!success) {
      payload
          .put("status", "FAILED")
          .putObject("error")
          .put("code", "INVALID_SCHEMA")
          .put("message", "승인 필드 오류")
          .putObject("details");
    }
    deliver(event, success ? "SUCCEEDED" : "FAILED");
    var collections = commands(change, "collection.execute");
    if (!success) {
      return Map.of("collections", collections.size(), "public", published(change));
    }
    assertThat(published(change)).isFalse();
    assertThat(collections).hasSize(sources);
    var shared = new HashSet<String>();
    for (var collection : collections) {
      var work = collection.get("payload");
      assertThat(shared.add(work.get("source_id").stringValue())).isTrue();
      assertThat(work.get("execution_reason").stringValue()).isEqualTo("INITIAL");
      assertThat(work.get("max_duration_seconds").intValue()).isEqualTo(600);
      assertThat(work.get("projects").size()).isEqualTo(1);
      var target = work.get("projects").get(0);
      assertThat(target.get("collection_mode").stringValue()).isEqualTo("FULL");
      assertThat(target.get("latest_records").isEmpty()).isTrue();
      assertThat(target.get("schema_version").intValue()).isEqualTo(1);
      assertThat(target.get("connector_revision").intValue()).isEqualTo(2);
      assertThat(target.get("schema")).isEqualTo(expected.get("schema"));
      assertThat(target.get("field_connectors"))
          .isEqualTo(
              Messages.example("analysis.completed")
                  .path("payload")
                  .path("candidate")
                  .path("source_configs")
                  .get(0)
                  .get("field_connectors"));
      assertThat(
              db.sql(
                      """
                      SELECT count(*) FROM job_execution_link l JOIN project_source s USING(project_source_id)
                      JOIN outbox o ON o.job_id=l.collection_job_id
                      WHERE l.request_job_id=? AND l.collection_job_id=? AND l.project_source_id=?
                        AND s.source_id=? AND o.worker_queue='priority'
                      """)
                  .params(
                      change,
                      id(collection, "job_id"),
                      id(target, "project_source_id"),
                      id(work, "source_id"))
                  .query(Integer.class)
                  .single())
          .isEqualTo(1);
    }
    var first = collections.getFirst().get("payload");
    return Map.of(
        "outbox", types(collections),
        "secondsPerSource", first.get("max_duration_seconds").intValue(),
        "mode", first.get("projects").get(0).get("collection_mode").stringValue());
  }

  private Object checkPreparation(
      UUID change, ObjectNode command, ObjectNode event, boolean prepared) {
    var sender = mock(WorkerCommandSender.class);
    var inputs = mock(CollectionInputs.class);
    // 프록시가 바깥 트랜잭션을 중단하지 않도록 직접 구성해 전체 시나리오를 함께 롤백한다.
    var publisher = new OutboxPublisher(db, transactions, sender, results, inputs, 60);
    var job = id(command, "job_id");
    var project = id(command.get("payload"), "project_id");
    var schema = command.get("payload").get("schema");
    var original =
        db.sql("SELECT payload::text FROM outbox WHERE job_id=?")
            .param(job)
            .query(String.class)
            .single();
    publishDue(publisher, job);
    verifyNoInteractions(inputs);
    verify(sender).send("ingestion", original);

    when(inputs.matchesPreparedV1(project, schema))
        .thenReturn(prepared)
        .thenThrow(new IllegalStateException("Prepared schema unavailable"))
        .thenReturn(true)
        .thenAnswer(call -> {
          // 조회 중 원래 작업의 결과가 도착하면 더 이상 재발행하지 않는다.
          deliver(event, "SUCCEEDED");
          return true;
        });
    // 준비 상태 조회만으로 해당 변경의 완료를 확정할 수 없으므로 같은 명령으로 결과를 복구한다.
    for (int i = 1; i <= 3; i++) {
      publishDue(publisher, job);
      verify(inputs, times(i)).matchesPreparedV1(project, schema);
      verify(sender, times(i + 1)).send("ingestion", original);
      assertThat(commands(change, "collection.execute")).isEmpty();
    }
    var observed = Map.of("collections", commands(change, "collection.execute").size());
    publishDue(publisher, job);
    verify(inputs, times(4)).matchesPreparedV1(project, schema);
    verifyNoMoreInteractions(sender);
    assertThat(commands(change, "schema.prepare")).containsExactly(command);
    assertThat(commands(change, "collection.execute")).hasSize(1);
    return observed;
  }

  private void publishDue(OutboxPublisher publisher, UUID job) {
    assertThat(
            db.sql("UPDATE outbox SET next_attempt_at='-infinity' WHERE job_id=?")
                .param(job)
                .update())
        .isEqualTo(1);
    publisher.publishNext();
  }

  public void verifyRejectedBegin() {
    transactions.executeWithoutResult(tx -> {
      tx.setRollbackOnly();
      var change = approve(1);
      var begin = commands(change, "dataset.apply").getFirst();
      var result = Messages.resultFor(begin, "dataset-end-result");
      var failure = result.putObject("payload");
      failure
          .put("project_id", begin.path("payload").path("project_id").stringValue())
          .put("change_job_id", change.toString())
          .put("operation", "BEGIN_CHANGE")
          .put("status", "FAILED")
          .putObject("error")
          .put("code", "CHANGE_PENDING")
          .put("message", "변경 진행 중")
          .putObject("details");
      var other = result.deepCopy().put("event_id", UUID.randomUUID().toString());
      ((ObjectNode) other.get("payload")).put("change_job_id", UUID.randomUUID().toString());
      assertThat(results.receive(other)).isEqualTo(Outcome.STALE);
      deliver(result, "FAILED");
      assertThat(commands(change, "dataset.apply")).hasSize(1);
      assertThat(commands(change, "schema.prepare")).isEmpty();
      assertThat(commands(change, "collection.execute")).isEmpty();
      assertThat(published(change)).isFalse();
    });
  }

  private void deliver(ObjectNode result, String expected) {
    assertThat(results.receive(result)).isEqualTo(Outcome.ACCEPTED);
    assertThat(results.receive(result)).isEqualTo(Outcome.DUPLICATE);
    var replay = result.deepCopy().put("event_id", UUID.randomUUID().toString());
    assertThat(results.receive(replay)).isIn(Outcome.DUPLICATE, Outcome.STALE);
    assertThat(
            db.sql("SELECT status FROM job WHERE job_id=? AND accepted_event_id=?")
                .params(id(result, "job_id"), id(result, "event_id"))
                .query(String.class)
                .single())
        .isEqualTo(expected);
  }

  private boolean published(UUID change) {
    // Control에서 현재 변경을 유지하고 아직 활성화한 프로젝트 출처가 없는지 검사한다.
    return db.sql(
            """
            SELECT EXISTS(SELECT 1 FROM project_source s WHERE s.project_id=p.project_id AND s.status='ACTIVE')
            FROM project p JOIN approved_change a USING(project_id)
            WHERE p.current_job_id=? AND p.status='APPLYING'
              AND a.change_job_id=p.current_job_id AND a.end_confirmed_at IS NULL
            """)
        .param(change)
        .query(Boolean.class)
        .single();
  }

  private List<ObjectNode> commands(UUID change, String type) {
    return db.sql(
            """
            SELECT o.payload::text FROM outbox o JOIN job j USING(job_id)
            WHERE o.message_type=? AND (j.parent_job_id=? OR EXISTS(
              SELECT 1 FROM job_execution_link l WHERE l.collection_job_id=j.job_id AND l.request_job_id=?))
            """)
        .params(type, change, change)
        .query((row, n) -> (ObjectNode) json.readTree(row.getString(1)))
        .list();
  }

  private static List<String> types(List<ObjectNode> commands) {
    return commands.stream().map(c -> c.get("command_type").stringValue()).toList();
  }

  private static UUID id(JsonNode node, String field) {
    return UUID.fromString(node.get(field).stringValue());
  }

  private UUID approve(int sources) {
    var event = Messages.example("analysis.completed");
    var payload = event.get("payload");
    var project = id(payload, "project_id");
    var analysis = id(payload, "analysis_id");
    var owner = UUID.randomUUID();
    var candidate = payload.get("candidate");
    ((ObjectNode) candidate.get("schema").get("fields").get(0)).put("display_order", 0);
    var configs = (ArrayNode) candidate.get("source_configs");
    var original = configs.get(0).get("project_source_id").stringValue();
    for (int i = 1; i < sources; i++) {
      var copy = (ObjectNode) configs.get(0).deepCopy();
      copy.put("project_source_id", UUID.randomUUID().toString());
      ((ObjectNode) copy.get("navigation")).put("list_url", "https://school.example/list/" + i);
      configs.add(copy);
    }
    db.sql(
            """
            INSERT INTO project(project_id,owner_id,name,collection_purpose,email_enabled,status,current_analysis_id)
            VALUES (?,?,'test','test',false,'AWAITING_APPROVAL',?)
            """)
        .params(project, owner, analysis)
        .update();
    db.sql(
            """
            INSERT INTO analysis(analysis_id,project_id,mode,current_revision,candidate_settings,status)
            VALUES(?,?,'INITIAL',1,CAST(? AS jsonb),'READY')
            """)
        .params(analysis, project, candidate.toString())
        .update();
    var job = id(event, "job_id");
    db.sql(
            "INSERT INTO job(job_id,project_id,analysis_id,job_type,status) VALUES(?,?,?,'ANALYSIS','SUCCEEDED')")
        .params(job, project, analysis)
        .update();
    var ref = (ObjectNode) payload.get("source_results").get(0).get("sample_ref");
    var sample = ref.put("bucket", bucket).toString();
    for (var config : configs) {
      var source = id(config, "project_source_id");
      db.sql(
              """
              INSERT INTO project_source(project_source_id,project_id,submitted_list_url,status)
              VALUES(?,?,?,'PENDING')
              """)
          .params(source, project, config.get("navigation").get("list_url").stringValue())
          .update();
      db.sql(
              """
              INSERT INTO source_validation(analysis_id,candidate_revision,project_source_id,validation_status,
                result_status,sample_ref,sample_revision,result_job_id,result_attempt_id)
              VALUES(?,1,?,'PASSED','SUCCEEDED',CAST(? AS jsonb),1,?,?)
              """)
          .params(
              analysis,
              source,
              sample.replace(original, source.toString()),
              job,
              id(payload, "attempt_id"))
          .update();
    }
    return approval.approve(owner, project, analysis, 1);
  }
}
