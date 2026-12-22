package com.weavo.ingestion.schema;

import static com.weavo.worker.infrastructure.messaging.MessageValidation.member;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.positiveInt;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.uuid;

import com.weavo.ingestion.job.Command;
import com.weavo.ingestion.job.ReceiptService;
import com.weavo.ingestion.job.ReceiptService.Outcome;
import com.weavo.ingestion.job.ReceiptService.Project;
import com.weavo.ingestion.job.Rejected;
import com.weavo.worker.infrastructure.messaging.MessageValidation;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 승인된 필드 정의를 비공개로 준비한다. 공개 버전은 바꾸지 않는다. */
@Service
public class SchemaService {
  private record Field(
      UUID id,
      String apiName,
      String displayName,
      String description,
      int order,
      String type,
      boolean nullable) {}

  private record Guard(String type, String status, int target) {}

  private record Existing(String status, UUID change) {}

  private final JdbcClient db;
  private final ReceiptService receipts;

  public SchemaService(JdbcClient db, ReceiptService receipts) {
    this.db = db;
    this.receipts = receipts;
  }

  public void prepare(Command command) {
    var payload = command.payload();
    var changeValue = member(payload, "change_job_id", "$.payload", false);
    uuid(changeValue, "$.payload.change_job_id", false);
    var change = UUID.fromString(changeValue.stringValue());
    var versionValue = member(payload, "schema_version", "$.payload", false);
    positiveInt(versionValue, "$.payload.schema_version");
    int version = versionValue.intValue();
    var schema = member(payload, "schema", "$.payload", false);
    MessageValidation.schema(schema, "$.payload.schema", false);

    receipts.process(
        command,
        false,
        project -> {
          var result =
              JsonMapper.shared()
                  .createObjectNode()
                  .put("project_id", command.projectId().toString())
                  .put("change_job_id", change.toString())
                  .put("schema_version", version);
          boolean succeeded =
              Rejected.capture(result, () -> prepare(project, change, version, fields(schema)));
          return new Outcome(
              "SCHEMA_PREPARE", change, version, succeeded, "schema.prepared", result);
        });
  }

  private void prepare(Project project, UUID change, int version, List<Field> fields) {
    var guard = requireOpen(project, change, version);
    var existing =
        db.sql(
                "SELECT status,change_job_id FROM project_schema WHERE project_id=? AND schema_version=?")
            .params(project.id(), version)
            .query((row, n) ->
                new Existing(row.getString("status"), row.getObject("change_job_id", UUID.class)))
            .optional()
            .orElse(null);
    if (existing == null) {
      insert(project.id(), change, version, fields);
      return;
    }
    if (!"PREPARED".equals(existing.status())) {
      throw new Rejected("REVISION_CONFLICT", "이미 공개된 스키마 버전입니다.");
    }
    boolean same = fields.equals(stored(project.id(), version));
    if (change.equals(existing.change())) {
      if (!same) throw new Rejected("REVISION_CONFLICT", "이 변경에서 준비한 정의와 다릅니다.");
      return;
    }
    // 열린 변경은 프로젝트당 하나이므로 다른 변경이 준비한 정의는 이미 종료된 변경의 것이다.
    if ("INITIAL".equals(guard.type())) {
      if (!same) throw new Rejected("REVISION_CONFLICT", "이미 승인된 최초 정의와 다릅니다.");
      db.sql("UPDATE project_schema SET change_job_id=? WHERE project_id=? AND schema_version=?")
          .params(change, project.id(), version)
          .update();
      return;
    }
    for (String table : List.of("record", "schema_field", "project_schema")) {
      db.sql("DELETE FROM " + table + " WHERE project_id=? AND schema_version=?")
          .params(project.id(), version)
          .update();
    }
    insert(project.id(), change, version, fields);
  }

  private Guard requireOpen(Project project, UUID change, int version) {
    if (project != null && !project.writable()) {
      throw new Rejected("PROJECT_DELETED", "삭제 중인 프로젝트입니다.");
    }
    var guard =
        project == null
            ? null
            : db.sql(
                    "SELECT change_type,status,target_schema_version FROM change_guard WHERE project_id=? AND change_job_id=?")
                .params(project.id(), change)
                .query((row, n) ->
                    new Guard(
                        row.getString("change_type"),
                        row.getString("status"),
                        row.getInt("target_schema_version")))
                .optional()
                .orElse(null);
    if (guard == null) throw new Rejected("REVISION_CONFLICT", "시작된 변경을 찾을 수 없습니다.");
    if (!"OPEN".equals(guard.status())) {
      throw new Rejected("CHANGE_CLOSED", "이미 종료된 변경입니다.");
    }
    if ("SOURCE_CHANGE".equals(guard.type()) || guard.target() != version) {
      throw new Rejected("REVISION_CONFLICT", "승인된 변경의 종류 또는 버전과 다릅니다.");
    }
    return guard;
  }

  private void insert(UUID project, UUID change, int version, List<Field> fields) {
    db.sql(
            "INSERT INTO project_schema(project_id,schema_version,status,change_job_id) VALUES (?,?,'PREPARED',?)")
        .params(project, version, change)
        .update();
    for (var field : fields) {
      db.sql(
              """
              INSERT INTO schema_field(project_id,schema_version,field_id,api_name,display_name,description,display_order,field_type,nullable)
              VALUES (?,?,?,?,?,?,?,?,?)
              """)
          .params(
              project,
              version,
              field.id(),
              field.apiName(),
              field.displayName(),
              field.description(),
              field.order(),
              field.type(),
              field.nullable())
          .update();
    }
  }

  private List<Field> stored(UUID project, int version) {
    return db.sql(
            "SELECT * FROM schema_field WHERE project_id=? AND schema_version=? ORDER BY display_order")
        .params(project, version)
        .query((row, n) ->
            new Field(
                row.getObject("field_id", UUID.class),
                row.getString("api_name"),
                row.getString("display_name"),
                row.getString("description"),
                row.getInt("display_order"),
                row.getString("field_type"),
                row.getBoolean("nullable")))
        .list();
  }

  /** 누락된 설명이나 순서를 임의로 채우지 않는다. 저장 순서로 정렬해 반환한다. */
  private static List<Field> fields(JsonNode schema) {
    var fields = new ArrayList<Field>();
    var ids = new HashSet<UUID>();
    var names = new HashSet<String>();
    var orders = new HashSet<Integer>();
    for (var value : schema.get("fields")) {
      var description = value.get("description");
      var order = value.get("display_order");
      if (description == null || order == null || order.isNull()) {
        throw new Rejected("INVALID_SCHEMA", "필드의 설명과 표시 순서가 필요합니다.");
      }
      var field =
          new Field(
              UUID.fromString(value.get("field_id").stringValue()),
              value.get("api_name").stringValue(),
              value.get("display_name").stringValue(),
              description.isNull() ? null : description.stringValue(),
              order.intValue(),
              value.get("type").stringValue(),
              value.get("nullable").booleanValue());
      if (!ids.add(field.id()) | !names.add(field.apiName()) | !orders.add(field.order())) {
        throw new Rejected("INVALID_SCHEMA", "필드 ID, API 이름, 표시 순서는 중복될 수 없습니다.");
      }
      fields.add(field);
    }
    if (fields.isEmpty()) throw new Rejected("INVALID_SCHEMA", "필드가 하나 이상 필요합니다.");
    fields.sort(Comparator.comparingInt(Field::order));
    return fields;
  }
}
