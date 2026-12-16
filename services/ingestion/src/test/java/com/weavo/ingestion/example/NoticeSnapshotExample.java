package com.weavo.ingestion.example;

import static com.weavo.worker.infrastructure.messaging.MessageValidation.array;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.commandType;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.fieldConnectors;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.invalid;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.nonnegative;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.objectReference;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.positiveInt;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.schema;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.text;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.uuid;

import com.weavo.extraction.FieldExtractor;
import com.weavo.extraction.FieldValueConverter;
import com.weavo.extraction.FieldValueProcessor;
import com.weavo.extraction.HtmlScope;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A fixed two-field training fixture. This reader has no queue acknowledgement or database writes.
 */
final class NoticeSnapshotExample {
  record Notice(String title, String body) {}

  private final String bucket;
  private final Function<String, String> objects;
  private final FieldValueProcessor processor;

  NoticeSnapshotExample(
      String bucket, Function<String, String> objects, FieldValueProcessor.Parser parser) {
    this.bucket = bucket;
    this.objects = objects;
    this.processor = new FieldValueProcessor(parser);
  }

  List<Notice> read(String body) {
    var command = JsonMapper.shared().readTree(body);
    if (!"ingestion.execute".equals(commandType(command))) invalid("command_type");
    var payload = command.get("payload");
    uuid(payload.get("project_id"), "project_id", false);
    positiveInt(payload.get("schema_version"), "schema_version");
    positiveInt(payload.get("connector_revision"), "connector_revision");
    if (!"APPEND".equals(payload.path("mode").stringValue())) invalid("mode");
    var schema = payload.path("schema");
    schema(schema, "schema", false);
    var connectors = payload.path("field_connectors");
    fieldConnectors(connectors, "field_connectors");
    var fields = schema.path("fields");
    if (fields.size() != 2 || connectors.size() != 2) invalid("fields");
    if (!"title".equals(fields.get(0).path("api_name").stringValue())
        || !"body".equals(fields.get(1).path("api_name").stringValue())) invalid("fields");
    var title = connector(fields.get(0), connectors, "LIST");
    var article = connector(fields.get(1), connectors, "DETAIL");
    uuid(payload.get("project_source_id"), "project_source_id", false);
    uuid(payload.get("source_id"), "source_id", false);
    var source = payload.get("project_source_id");
    var ref = payload.path("snapshot_ref");
    objectReference(ref, "snapshot_ref", false);
    var key = ref.get("key").stringValue();
    var parent = command.path("parent_job_id");
    uuid(parent, "parent_job_id", false);
    String prefix = "collections/" + parent.stringValue() + "/attempts/";
    if (!bucket.equals(ref.path("bucket").stringValue())
        || !key.startsWith(prefix)
        || !key.substring(prefix.length()).matches("[a-f0-9-]{36}/manifest[.]json"))
      invalid("snapshot_ref");
    var manifest = JsonMapper.shared().readTree(objects.apply(key));
    uuid(manifest.get("attempt_id"), "attempt_id", false);
    String folder = prefix + manifest.get("attempt_id").stringValue() + "/";
    if (!key.equals(folder + "manifest.json")
        || !parent.equals(manifest.path("collection_job_id"))
        || !payload.get("source_id").equals(manifest.path("source_id"))
        || !manifest.path("format_version").isIntegralNumber()
        || manifest.path("format_version").asInt() != 1) invalid("manifest");

    var notices = new ArrayList<Notice>();
    for (var page : array(manifest.get("list_snapshots"), "list_snapshots")) {
      var list = readHtml(page, folder + "lists/");
      for (var item : array(page.get("items"), "items")) {
        if (!participates(item, source)) continue;
        nonnegative(item.get("item_index"), "item_index", false);
        if (!item.get("item_index").canConvertToInt()) invalid("item_index");
        var row =
            list.selectItem(
                text(page.get("item_selector"), "item_selector"),
                item.get("item_index").intValue());
        var detail = detailFor(item, source, article.get("field_id"));
        var detailPage = readHtml(detail, folder + "details/");
        notices.add(
            new Notice(
                extract(row, title, fields.get(0)), extract(detailPage, article, fields.get(1))));
      }
    }
    return List.copyOf(notices);
  }

  private static JsonNode connector(JsonNode field, JsonNode connectors, String location) {
    for (var connector : connectors) {
      if (field.get("field_id").equals(connector.get("field_id"))
          && location.equals(connector.path("location").stringValue())
          && "TEXT".equals(connector.path("extract").path("type").stringValue())) return connector;
    }
    throw new IllegalArgumentException("Missing notice connector");
  }

  private static boolean participates(JsonNode item, JsonNode source) {
    for (var failed : item.path("failed_project_source_ids"))
      if (source.equals(failed)) return false;
    for (var url : array(item.get("source_urls"), "source_urls")) {
      if (source.equals(url.path("project_source_id"))) return true;
    }
    return false;
  }

  private static JsonNode detailFor(JsonNode item, JsonNode source, JsonNode fieldId) {
    for (var detail : array(item.get("details"), "details")) {
      for (var consumer : array(detail.get("consumers"), "consumers")) {
        if (source.equals(consumer.path("project_source_id"))) {
          for (var id : array(consumer.get("field_ids"), "field_ids"))
            if (fieldId.equals(id)) return detail;
        }
      }
    }
    throw new IllegalArgumentException("Missing detail for notice");
  }

  private HtmlScope readHtml(JsonNode page, String directory) {
    var ref = page.path("object_ref");
    objectReference(ref, "object_ref", false);
    String key = ref.get("key").stringValue();
    if (!bucket.equals(ref.get("bucket").stringValue())
        || !key.startsWith(directory)
        || !key.substring(directory.length()).matches("[A-Za-z0-9_-]+[.]html"))
      invalid("object_ref");
    return HtmlScope.parse(objects.apply(key), text(page.get("url"), "url"));
  }

  private String extract(HtmlScope scope, JsonNode connector, JsonNode field) {
    var raw = FieldExtractor.extractText(scope, text(connector.get("selector"), "selector"));
    var parser = connector.get("parser");
    String code = parser == null || parser.isNull() ? null : text(parser.get("code"), "code");
    var result =
        processor.process(
            raw, code, FieldValueConverter.Type.STRING, field.get("nullable").booleanValue());
    if (result.failure() != null)
      throw new IllegalArgumentException("Notice extraction failed: " + result.failure().stage());
    return (String) result.value();
  }
}
