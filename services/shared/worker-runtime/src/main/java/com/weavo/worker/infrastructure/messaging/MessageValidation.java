package com.weavo.worker.infrastructure.messaging;

import java.net.URI;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/** Validates the parts of the worker message contract shared across services. */
public final class MessageValidation {
  private static final Pattern UUID_V4 =
      Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
  private static final Pattern UTC_TIMESTAMP =
      Pattern.compile("\\d{4}-\\d{2}-\\d{2}[Tt]\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?(?:[Zz]|\\+00:00)");
  private static final Set<String> FIELD_TYPES =
      Set.of("string", "number", "boolean", "date", "datetime", "url");

  private MessageValidation() {}

  public static String commandType(JsonNode root) {
    object(root, "$", false);
    version(root, "$");
    String type = text(member(root, "command_type", "$", false), "$.command_type");
    uuid(member(root, "job_id", "$", false), "$.job_id", false);
    uuid(member(root, "parent_job_id", "$", true), "$.parent_job_id", true);
    timestamp(member(root, "requested_at", "$", false), "$.requested_at", false);
    timestamp(member(root, "expires_at", "$", false), "$.expires_at", false);
    JsonNode payload = member(root, "payload", "$", false);
    object(payload, "$.payload", false);
    return type;
  }

  public static String eventType(JsonNode root) {
    object(root, "$", false);
    version(root, "$");
    String type = text(member(root, "event_type", "$", false), "$.event_type");
    uuid(member(root, "event_id", "$", false), "$.event_id", false);
    uuid(member(root, "job_id", "$", false), "$.job_id", false);
    timestamp(member(root, "occurred_at", "$", false), "$.occurred_at", false);
    JsonNode payload = member(root, "payload", "$", false);
    object(payload, "$.payload", false);
    return type;
  }

  public static void schema(JsonNode schema, String path, boolean nullable) {
    if (object(schema, path, nullable) == null) {
      return;
    }
    JsonNode fields = array(member(schema, "fields", path, false), path + ".fields");
    for (int i = 0; i < fields.size(); i++) {
      String itemPath = path + ".fields[" + i + "]";
      JsonNode field = object(fields.get(i), itemPath, false);
      uuid(member(field, "field_id", itemPath, false), itemPath + ".field_id", false);
      text(member(field, "api_name", itemPath, false), itemPath + ".api_name");
      text(member(field, "display_name", itemPath, false), itemPath + ".display_name");
      choice(member(field, "type", itemPath, false), itemPath + ".type", FIELD_TYPES);
      bool(member(field, "nullable", itemPath, false), itemPath + ".nullable");
      JsonNode description = field.get("description");
      if (description != null && !description.isNull() && !description.isTextual()) {
        invalid(itemPath + ".description");
      }
      JsonNode displayOrder = field.get("display_order");
      if (displayOrder != null) {
        nonnegative(displayOrder, itemPath + ".display_order", true);
        if (!displayOrder.isNull() && !displayOrder.canConvertToInt()) {
          invalid(itemPath + ".display_order");
        }
      }
      JsonNode reason = field.get("recommendation_reason");
      if (reason != null && !reason.isNull() && !reason.isTextual()) {
        invalid(itemPath + ".recommendation_reason");
      }
    }
  }

  public static void fieldConnectors(JsonNode connectors, String path) {
    array(connectors, path);
    for (int i = 0; i < connectors.size(); i++) {
      String itemPath = path + "[" + i + "]";
      JsonNode connector = object(connectors.get(i), itemPath, false);
      uuid(member(connector, "field_id", itemPath, false), itemPath + ".field_id", false);
      JsonNode extract = connector.get("extract");
      if (extract != null && !extract.isNull()) {
        object(extract, itemPath + ".extract", false);
        text(member(extract, "type", itemPath + ".extract", false), itemPath + ".extract.type");
        JsonNode attribute = member(extract, "attribute", itemPath + ".extract", true);
        if (!attribute.isNull()) {
          text(attribute, itemPath + ".extract.attribute");
        }
      }
      JsonNode detail = connector.get("detail_navigation");
      if (detail != null && !detail.isNull()) {
        object(detail, itemPath + ".detail_navigation", false);
        JsonNode open = member(detail, "open", itemPath + ".detail_navigation", false);
        JsonNode returnRule = member(detail, "return", itemPath + ".detail_navigation", false);
        optionalString(open, "url_attribute", itemPath + ".detail_navigation.open");
        optionalString(returnRule, "selector", itemPath + ".detail_navigation.return");
      }
      // Rule records validate location, selector and navigation combinations.
    }
  }

  public static void navigation(JsonNode navigation, String path) {
    object(navigation, path, false);
    JsonNode pagination = member(navigation, "pagination", path, false);
    object(pagination, path + ".pagination", false);
    optionalString(pagination, "url_template", path + ".pagination");
    optionalInteger(pagination, "start", path + ".pagination");
    optionalInteger(pagination, "step", path + ".pagination");
  }

  private static void optionalString(JsonNode parent, String name, String path) {
    object(parent, path, false);
    JsonNode value = parent.get(name);
    if (value != null && !value.isTextual()) {
      invalid(path + "." + name);
    }
  }

  private static void optionalInteger(JsonNode parent, String name, String path) {
    object(parent, path, false);
    JsonNode value = parent.get(name);
    if (value != null && (!value.isIntegralNumber() || !value.canConvertToInt())) {
      invalid(path + "." + name);
    }
  }

  public static void latestRecords(JsonNode records, JsonNode schema, String path) {
    array(records, path);
    if (records.size() > 3) {
      invalid(path);
    }
    for (int i = 0; i < records.size(); i++) {
      String itemPath = path + "[" + i + "]";
      JsonNode record = object(records.get(i), itemPath, false);
      JsonNode values =
          object(
              member(record, "field_values", itemPath, false), itemPath + ".field_values", false);
      for (JsonNode field : schema.get("fields")) {
        if (!values.has(field.get("field_id").asText())) {
          invalid(itemPath + ".field_values");
        }
      }
      for (var entry : values.properties()) {
        if (!UUID_V4.matcher(entry.getKey()).matches()) {
          invalid(itemPath + ".field_values.<key>");
        }
        JsonNode value = entry.getValue();
        if (!(value.isNull() || value.isTextual() || value.isNumber() || value.isBoolean())) {
          invalid(itemPath + ".field_values.<value>");
        }
        if ((value.isFloat() || value.isDouble()) && !Double.isFinite(value.doubleValue())) {
          invalid(itemPath + ".field_values.<value>");
        }
      }
    }
  }

  public static void objectReference(JsonNode ref, String path, boolean nullable) {
    if (object(ref, path, nullable) == null) {
      return;
    }
    text(member(ref, "bucket", path, false), path + ".bucket");
    text(member(ref, "key", path, false), path + ".key");
  }

  public static void messageError(JsonNode error, String path, boolean nullable) {
    if (object(error, path, nullable) == null) {
      return;
    }
    text(member(error, "code", path, false), path + ".code");
    JsonNode stage = error.get("stage");
    if (stage != null) {
      text(stage, path + ".stage");
    }
    text(member(error, "message", path, false), path + ".message");
    object(member(error, "details", path, false), path + ".details", false);
    JsonNode retryable = error.get("retryable");
    if (retryable != null) {
      bool(retryable, path + ".retryable");
    }
    JsonNode evidence = error.get("failure_evidence");
    if (evidence != null) {
      array(evidence, path + ".failure_evidence");
      for (int i = 0; i < evidence.size(); i++) {
        String itemPath = path + ".failure_evidence[" + i + "]";
        JsonNode item = object(evidence.get(i), itemPath, false);
        uuid(
            member(item, "project_source_id", itemPath, false),
            itemPath + ".project_source_id",
            false);
        uuid(member(item, "field_id", itemPath, false), itemPath + ".field_id", false);
        objectReference(member(item, "ref", itemPath, false), itemPath + ".ref", false);
        timestamp(member(item, "expires_at", itemPath, false), itemPath + ".expires_at", false);
      }
    }
  }

  private static void version(JsonNode root, String path) {
    JsonNode value = member(root, "format_version", path, false);
    if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() != 1) {
      invalid(path + ".format_version");
    }
  }

  public static JsonNode member(JsonNode parent, String name, String path, boolean nullable) {
    object(parent, path, false);
    JsonNode value = parent.get(name);
    if (value == null || (value.isNull() && !nullable)) {
      invalid(path + "." + name);
    }
    return value;
  }

  public static JsonNode object(JsonNode node, String path, boolean nullable) {
    if (node == null || node.isNull()) {
      if (nullable) {
        return null;
      }
      invalid(path);
    }
    if (!node.isObject()) {
      invalid(path);
    }
    return node;
  }

  public static JsonNode array(JsonNode node, String path) {
    if (node == null || !node.isArray()) {
      invalid(path);
    }
    return node;
  }

  public static String text(JsonNode node, String path) {
    if (node == null || !node.isTextual() || node.textValue().isBlank()) {
      invalid(path);
    }
    return node.textValue();
  }

  public static String choice(JsonNode node, String path, Set<String> allowed) {
    String value = text(node, path);
    if (!allowed.contains(value)) {
      invalid(path);
    }
    return value;
  }

  public static void uuid(JsonNode node, String path, boolean nullable) {
    if (node == null || node.isNull()) {
      if (nullable) {
        return;
      }
      invalid(path);
    }
    if (!node.isTextual() || !UUID_V4.matcher(node.textValue()).matches()) {
      invalid(path);
    }
  }

  public static void timestamp(JsonNode node, String path, boolean nullable) {
    if (node == null || node.isNull()) {
      if (nullable) {
        return;
      }
      invalid(path);
    }
    if (!node.isTextual() || !UTC_TIMESTAMP.matcher(node.textValue()).matches()) {
      invalid(path);
    }
    String value = node.textValue().replace('t', 'T').replace('z', 'Z');
    int dot = value.indexOf('.');
    if (dot >= 0) {
      int zone = value.endsWith("Z") ? value.length() - 1 : value.length() - 6;
      if (zone - dot - 1 > 9) {
        value = value.substring(0, dot + 10) + value.substring(zone);
      }
    }
    try {
      if (!OffsetDateTime.parse(value).getOffset().equals(ZoneOffset.UTC)) {
        invalid(path);
      }
    } catch (DateTimeParseException exception) {
      throw ContractViolationException.fromRedactedCause(
          path + " has an invalid timestamp", exception);
    }
  }

  public static void httpUrl(JsonNode node, String path) {
    String value = text(node, path);
    final URI uri;
    try {
      uri = URI.create(value);
    } catch (IllegalArgumentException exception) {
      throw ContractViolationException.fromRedactedCause(path + " has an invalid URL", exception);
    }
    if (!uri.isAbsolute()
        || uri.getHost() == null
        || !("http".equalsIgnoreCase(uri.getScheme())
            || "https".equalsIgnoreCase(uri.getScheme()))) {
      invalid(path);
    }
  }

  public static void positiveInt(JsonNode node, String path) {
    positive(node, path, false);
    if (!node.canConvertToInt()) {
      invalid(path);
    }
  }

  public static void positive(JsonNode node, String path, boolean nullable) {
    nonnegative(node, path, nullable);
    if (!node.isNull() && node.longValue() == 0) {
      invalid(path);
    }
  }

  public static void nonnegative(JsonNode node, String path, boolean nullable) {
    if (node == null || node.isNull()) {
      if (nullable) {
        return;
      }
      invalid(path);
    }
    if (!node.isIntegralNumber() || !node.canConvertToLong() || node.longValue() < 0) {
      invalid(path);
    }
  }

  public static void bool(JsonNode node, String path) {
    if (node == null || !node.isBoolean()) {
      invalid(path);
    }
  }

  public static void invalid(String path) {
    throw new ContractViolationException(path);
  }
}
