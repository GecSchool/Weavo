package com.weavo.control.analysis.application;

import com.weavo.siteaccess.rule.Navigation;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
class ApprovedSourceMappings {
  private final JdbcClient db;
  private final ObjectMapper json;

  ApprovedSourceMappings(JdbcClient db, ObjectMapper json) {
    this.db = db;
    this.json = json;
  }

  void connect(UUID project, Set<String> targets, Map<String, ObjectNode> configs, int version) {
    var byUrl = new TreeMap<String, List<String>>();
    for (String id : targets) {
      String url =
          Navigation.normalizedListUrl(
              configs.get(id).path("navigation").path("list_url").asString(""));
      byUrl.computeIfAbsent(url, k -> new ArrayList<>()).add(id);
    }
    // An absent row cannot be locked. Serialize approvals of the same URL, in a fixed order.
    for (var group : byUrl.entrySet()) {
      String url = group.getKey();
      db.sql("SELECT pg_advisory_xact_lock(hashtextextended(?,0))")
          .param(url)
          .query((r, n) -> true)
          .single();
      for (String id : group.getValue()) {
        var config = configs.get(id);
        var rules = config.get("navigation");
        var navigation = json.treeToValue(rules, Navigation.class);
        var shared =
            db
                .sql(
                    "SELECT source_id,list_navigation_rules::text FROM shared_source WHERE list_url=? AND status='ACTIVE' ORDER BY source_id")
                .param(url)
                .query(
                    (r, n) -> Map.entry(r.getObject(1, UUID.class), json.readTree(r.getString(2))))
                .list()
                .stream()
                .filter(entry ->
                    navigation.hasSameSourceAs(
                        json.treeToValue(entry.getValue(), Navigation.class)))
                .map(Map.Entry::getKey)
                .findFirst()
                .orElseGet(() -> {
                  var key = UUID.randomUUID();
                  db.sql(
                          "INSERT INTO shared_source(source_id,list_url,navigation_revision,list_navigation_rules,status) VALUES(?,?,1,CAST(? AS jsonb),'ACTIVE')")
                      .params(key, url, rules.toString())
                      .update();
                  return key;
                });
        var source = UUID.fromString(id);
        int revision = config.get("connector_revision").intValue();
        int changed =
            db.sql(
                    "UPDATE project_source SET source_id=?,connector_revision=?,status='APPLYING' WHERE project_id=? AND project_source_id=? AND status='PENDING'")
                .params(shared, revision, project, source)
                .update();
        if (changed != 1) throw new CandidateApproval.ValidationIncomplete();
        db.sql(
                """
                INSERT INTO field_connector(project_source_id,schema_version,field_id,connector_revision,location,detail_navigation,selector,extract_type,extract_attribute,parser_code)
                SELECT ?,?,(f->>'field_id')::uuid,?,f->>'location',nullif(f->'detail_navigation','null'::jsonb),f->>'selector',
                  f->'extract'->>'type',f->'extract'->>'attribute',f->'parser'->>'code'
                FROM jsonb_array_elements(CAST(? AS jsonb)) AS f
                """)
            .params(source, version, revision, config.get("field_connectors").toString())
            .update();
      }
    }
  }
}
