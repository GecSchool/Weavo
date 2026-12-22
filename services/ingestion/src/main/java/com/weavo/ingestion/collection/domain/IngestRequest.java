package com.weavo.ingestion.collection.domain;

import static com.weavo.worker.infrastructure.messaging.MessageValidation.choice;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.fieldConnectors;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.invalid;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.member;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.object;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.objectReference;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.positiveInt;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.text;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.uuid;

import com.weavo.extraction.FieldValueConverter.Type;
import com.weavo.ingestion.collection.domain.WriteMode.ChangeType;
import com.weavo.worker.infrastructure.messaging.MessageValidation;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** 형식을 검증한 적재 요청. 저장된 정의·가드와의 일치는 쓰기 시점에 따로 확인한다. */
public record IngestRequest(
    UUID project,
    UUID projectSource,
    UUID source,
    WriteMode mode,
    ChangeType changeType,
    int schemaVersion,
    int connectorRevision,
    UUID change,
    String bucket,
    String snapshotKey,
    List<Field> fields) {
  private static final String PATH = "$.payload";

  public enum Location {
    LIST,
    DETAIL,
    ABSENT
  }

  /** attribute가 null이면 텍스트를 추출한다. */
  public record Field(
      UUID id,
      String apiName,
      Type type,
      boolean nullable,
      Location location,
      String selector,
      String attribute,
      String parserCode) {}

  /** 정기·수동 수집만 일부 행의 실패나 필수 null을 빼고 적재한다. */
  public boolean recurring() {
    return changeType == null;
  }

  public static IngestRequest read(JsonNode payload) {
    var mode =
        WriteMode.valueOf(
            choice(
                member(payload, "mode", PATH, false),
                PATH + ".mode",
                Set.of("APPEND", "APPROVED_SOURCE_APPEND", "PREPARE")));
    var change = member(payload, "change_job_id", PATH, true);
    uuid(change, PATH + ".change_job_id", true);
    var version = member(payload, "schema_version", PATH, false);
    positiveInt(version, PATH + ".schema_version");
    var revision = member(payload, "connector_revision", PATH, false);
    positiveInt(revision, PATH + ".connector_revision");
    var ref = member(payload, "snapshot_ref", PATH, false);
    objectReference(ref, PATH + ".snapshot_ref", false);
    return new IngestRequest(
        id(payload, "project_id"),
        id(payload, "project_source_id"),
        id(payload, "source_id"),
        mode,
        mode.requiredChange(!change.isNull()).orElse(null),
        version.intValue(),
        revision.intValue(),
        change.isNull() ? null : UUID.fromString(change.stringValue()),
        ref.get("bucket").stringValue(),
        ref.get("key").stringValue(),
        fields(payload));
  }

  private static List<Field> fields(JsonNode payload) {
    var schema = member(payload, "schema", PATH, false);
    MessageValidation.schema(schema, PATH + ".schema", false);
    var connectors = member(payload, "field_connectors", PATH, false);
    fieldConnectors(connectors, PATH + ".field_connectors");
    var byField = new HashMap<String, JsonNode>();
    for (var connector : connectors) {
      if (byField.put(connector.get("field_id").stringValue(), connector) != null) {
        invalid(PATH + ".field_connectors");
      }
    }
    var fields = new ArrayList<Field>();
    var names = new HashSet<String>();
    for (var field : schema.get("fields")) {
      var connector = byField.remove(field.get("field_id").stringValue());
      if (connector == null || !names.add(field.get("api_name").stringValue())) {
        invalid(PATH + ".field_connectors");
      }
      fields.add(field(field, connector));
    }
    if (fields.isEmpty() || !byField.isEmpty()) invalid(PATH + ".field_connectors");
    return List.copyOf(fields);
  }

  private static Field field(JsonNode field, JsonNode connector) {
    String path = PATH + ".field_connectors[]";
    var location =
        Location.valueOf(
            choice(
                member(connector, "location", path, false),
                path + ".location",
                Set.of("LIST", "DETAIL", "ABSENT")));
    String selector = null;
    String attribute = null;
    String code = null;
    if (location == Location.ABSENT) {
      if (connector.hasNonNull("selector") || connector.hasNonNull("parser")) invalid(path);
    } else {
      selector = text(connector.get("selector"), path + ".selector");
      var extract = object(connector.get("extract"), path + ".extract", false);
      var type = choice(extract.get("type"), path + ".extract.type", Set.of("TEXT", "ATTRIBUTE"));
      boolean text = "TEXT".equals(type);
      if (text == extract.hasNonNull("attribute")) invalid(path + ".extract.attribute");
      if (!text) attribute = extract.get("attribute").stringValue();
      var parser = connector.get("parser");
      if (parser != null && !parser.isNull()) {
        code = text(member(parser, "code", path + ".parser", false), path + ".parser.code");
      }
    }
    return new Field(
        UUID.fromString(field.get("field_id").stringValue()),
        field.get("api_name").stringValue(),
        Type.valueOf(field.get("type").stringValue().toUpperCase(Locale.ROOT)),
        field.get("nullable").booleanValue(),
        location,
        selector,
        attribute,
        code);
  }

  private static UUID id(JsonNode payload, String name) {
    var value = member(payload, name, PATH, false);
    uuid(value, PATH + "." + name, false);
    return UUID.fromString(value.stringValue());
  }
}
