package com.weavo.ingestion.dataset;

import com.weavo.testing.Messages;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 새 프로젝트 하나의 명령과 관측. 동시성 검증을 위해 실제로 커밋하고 close에서 지운다. */
public final class ChangeFixture implements AutoCloseable {
  public final UUID project = UUID.randomUUID();
  public final UUID change = UUID.randomUUID();
  private final JdbcClient db;

  public ChangeFixture(JdbcClient db) {
    this.db = db;
  }

  /** 문서의 예시에서 프로젝트와 변경 ID만 바꾼다. */
  public ObjectNode command(String example) {
    return command(example, change);
  }

  public ObjectNode command(String example, UUID changeJob) {
    var message = Messages.example(example, Instant.now());
    message.put("parent_job_id", changeJob.toString());
    payload(message)
        .put("project_id", project.toString())
        .put("change_job_id", changeJob.toString());
    return message;
  }

  public ObjectNode initial() {
    var message = command("dataset-begin-change");
    var payload = payload(message);
    payload.put("change_type", "INITIAL").putNull("expected_schema_version");
    payload.set("target_project_source_ids", payload.get("add_project_source_ids"));
    payload.putArray("add_project_source_ids");
    payload.putArray("delete_project_source_ids");
    return message;
  }

  public static ObjectNode payload(ObjectNode message) {
    return (ObjectNode) message.get("payload");
  }

  public static UUID source(ObjectNode begin, String list) {
    return UUID.fromString(payload(begin).get(list).get(0).stringValue());
  }

  public void publish(int version) {
    db.sql(
            "INSERT INTO project_data_state(project_id,active_schema_version,schema_metadata_revision,dataset_revision,write_state) VALUES (?,?,1,20,'ACTIVE')")
        .params(project, version)
        .update();
    db.sql("INSERT INTO project_schema(project_id,schema_version,status) VALUES (?,?,'PUBLISHED')")
        .params(project, version)
        .update();
  }

  /** 적재 기능이 남길 처리 기록을 대신 넣는다. */
  public UUID receipt(String mode, String status, UUID source) {
    var job = UUID.randomUUID();
    db.sql(
            "INSERT INTO ingestion_receipt(job_id,project_id,project_source_id,change_job_id,status,operation_or_mode,request_hash) VALUES (?,?,?,?,?,?,'seed')")
        .params(job, project, source, change, status, mode)
        .update();
    return job;
  }

  public void record(UUID source) {
    db.sql(
            "INSERT INTO record(project_id,project_source_id,schema_version,field_values,collected_at) VALUES (?,?,1,'{}',now())")
        .params(project, source)
        .update();
  }

  public long records() {
    return db.sql("SELECT count(*) FROM record WHERE project_id=?")
        .param(project)
        .query(Long.class)
        .single();
  }

  public List<JsonNode> results(ObjectNode command) {
    return db
        .sql("SELECT payload::text FROM result_outbox WHERE job_id=?")
        .param(UUID.fromString(command.get("job_id").stringValue()))
        .query(String.class)
        .list()
        .stream()
        .map(JsonMapper.shared()::readTree)
        .toList();
  }

  public String state() {
    return db.sql("SELECT status FROM change_guard WHERE project_id=? AND change_job_id=?")
        .params(project, change)
        .query(String.class)
        .optional()
        .orElse("NONE");
  }

  @Override
  public void close() {
    db.sql(
            "DELETE FROM result_outbox WHERE job_id IN (SELECT job_id FROM ingestion_receipt WHERE project_id=?)")
        .param(project)
        .update();
    for (String table :
        List.of(
            "ingestion_receipt",
            "api_key",
            "record",
            "source_write_guard",
            "change_guard",
            "schema_field",
            "project_schema",
            "project_data_state")) {
      db.sql("DELETE FROM " + table + " WHERE project_id=?").param(project).update();
    }
  }
}
