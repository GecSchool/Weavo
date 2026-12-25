package com.weavo.control.analysis.application;

import com.weavo.siteaccess.rule.FieldConnector;
import com.weavo.siteaccess.rule.Navigation;
import com.weavo.worker.infrastructure.messaging.AnalysisResultValidation;
import java.util.*;
import tools.jackson.databind.*;
import tools.jackson.databind.node.*;

final class CandidatePatch {
  record Change(ObjectNode candidate, Set<String> affected) {}

  static void check(boolean ok, String path) {
    if (!ok) throw new IllegalArgumentException(path);
  }

  static void keys(JsonNode node, String path, String... allowed) {
    check(node.isObject() && Set.of(allowed).containsAll(node.propertyNames()), path);
  }

  static Map<String, ObjectNode> index(JsonNode array, String key) {
    check(array.isArray(), key);
    var result = new LinkedHashMap<String, ObjectNode>();
    for (var item : array) {
      String id = item.path(key).asString("");
      check(
          id.matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
              && item.isObject()
              && result.put(id, (ObjectNode) item) == null,
          key);
    }
    return result;
  }

  static Set<String> ids(JsonNode a, String path) {
    check(a.isArray(), path);
    var set = new LinkedHashSet<String>();
    for (var n : a) check(n.isTextual() && set.add(n.stringValue()), path);
    return set;
  }

  static Change apply(
      ObjectMapper json, ObjectNode original, JsonNode patch, Map<String, String> sources) {
    keys(
        patch,
        "candidate",
        "expected_revision",
        "fields",
        "source_rules",
        "delete_field_ids",
        "excluded_project_source_ids");
    var c = original.deepCopy();
    var schema = (ObjectNode) c.get("schema");
    var fields = index(schema.get("fields"), "field_id");
    var configs = index(c.get("source_configs"), "project_source_id");
    Set<String> affected = new HashSet<>();
    Set<String> removed =
        ids(
            patch.path("delete_field_ids").isMissingNode()
                ? json.createArrayNode()
                : patch.get("delete_field_ids"),
            "delete_field_ids");
    check(fields.keySet().containsAll(removed), "delete_field_ids");
    for (String id : removed) fields.remove(id);
    if (!removed.isEmpty()) {
      affected.addAll(configs.keySet());
      var mappings = c.putArray("candidate_mappings");
      for (var m : original.get("candidate_mappings"))
        if (!removed.contains(m.get("field_id").stringValue())) mappings.add(m);
    }
    if (patch.has("fields"))
      for (var entry : index(patch.get("fields"), "field_id").entrySet()) {
        var id = entry.getKey();
        var update = entry.getValue();
        keys(
            update,
            "fields",
            "field_id",
            "display_name",
            "api_name",
            "type",
            "description",
            "display_order",
            "nullable");
        check(!removed.contains(id), "fields");
        if (update.has("nullable"))
          check(
              update.path("nullable").isBoolean() && update.get("nullable").booleanValue(),
              "fields.nullable");
        var field =
            fields.computeIfAbsent(
                id, k -> json.createObjectNode().putNull("recommendation_reason"));
        if (!field.has("field_id")
            || (update.has("type") && !update.get("type").equals(field.get("type"))))
          affected.addAll(configs.keySet());
        field.setAll(update);
      }
    var names = new HashSet<String>();
    var orders = new HashSet<Integer>();
    check(!fields.isEmpty(), "fields");
    for (var f : fields.values()) {
      var name = f.path("api_name").asString("");
      check(
          name.length() <= 64
              && name.matches("[a-z][a-z0-9]*(_[a-z0-9]+)*")
              && !Set.of("record_id", "project_id", "source_id", "source_url", "collected_at")
                  .contains(name)
              && names.add(name),
          "fields.api_name");
      var order = f.path("display_order");
      check(
          order.isIntegralNumber()
              && order.canConvertToInt()
              && order.intValue() >= 0
              && orders.add(order.intValue()),
          "fields.display_order");
      check(f.path("nullable").isBoolean(), "fields.nullable");
    }
    schema.set("fields", json.valueToTree(fields.values()));
    var updates =
        patch.has("source_rules")
            ? index(patch.get("source_rules"), "project_source_id")
            : Map.<String, ObjectNode>of();
    check(sources.keySet().containsAll(updates.keySet()), "source_rules");
    for (String id : updates.keySet())
      if (!configs.containsKey(id)) {
        var config =
            ((ArrayNode) c.get("source_configs"))
                .addObject()
                .put("project_source_id", id)
                .put("connector_revision", 1);
        config.putArray("field_connectors");
        configs.put(id, config);
      }
    for (var entry : configs.entrySet()) {
      var id = entry.getKey();
      var config = entry.getValue();
      var before = config.deepCopy();
      var links = index(config.get("field_connectors"), "field_id");
      removed.forEach(links::remove);
      var change = updates.get(id);
      if (change != null) {
        keys(change, "source_rules", "project_source_id", "navigation", "field_connectors");
        if (change.has("navigation")) config.set("navigation", change.get("navigation"));
        if (change.has("field_connectors"))
          for (var link : index(change.get("field_connectors"), "field_id").entrySet()) {
            keys(
                link.getValue(),
                "source_rules.field_connectors",
                "field_id",
                "location",
                "selector",
                "extract",
                "parser",
                "detail_navigation");
            links
                .computeIfAbsent(link.getKey(), k -> json.createObjectNode())
                .setAll(link.getValue());
          }
      }
      check(links.keySet().equals(fields.keySet()), "source_rules.field_connectors");
      config.set("field_connectors", json.valueToTree(links.values()));
      if (!before.equals(config)) {
        check(config.path("navigation").isObject(), "source_rules.navigation");
        check(
            Navigation.normalizedListUrl(sources.get(id))
                .equals(
                    Navigation.normalizedListUrl(
                        config.path("navigation").path("list_url").asString(""))),
            "source_rules.navigation.list_url");
        try {
          json.treeToValue(config.get("navigation"), Navigation.class);
          for (var link : links.values()) json.treeToValue(link, FieldConnector.class);
        } catch (RuntimeException invalid) {
          throw new IllegalArgumentException("source_rules", invalid);
        }
        affected.add(id);
      }
    }
    var oldExcluded = ids(c.get("excluded_project_source_ids"), "excluded_project_source_ids");
    if (patch.has("excluded_project_source_ids")) {
      var excluded = ids(patch.get("excluded_project_source_ids"), "excluded_project_source_ids");
      check(
          sources.keySet().containsAll(excluded) && excluded.size() < sources.size(),
          "excluded_project_source_ids");
      for (String id : oldExcluded)
        if (!excluded.contains(id) && configs.containsKey(id)) affected.add(id);
      c.set("excluded_project_source_ids", patch.get("excluded_project_source_ids"));
    }
    affected.removeAll(ids(c.get("excluded_project_source_ids"), "excluded_project_source_ids"));
    AnalysisResultValidation.candidate(c, "candidate");
    return new Change(c, affected);
  }
}
