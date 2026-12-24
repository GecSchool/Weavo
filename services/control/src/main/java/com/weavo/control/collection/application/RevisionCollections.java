package com.weavo.control.collection.application;

import com.weavo.control.job.application.JobLedger;
import com.weavo.siteaccess.rule.Navigation;
import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import com.weavo.worker.infrastructure.messaging.MessageValidation;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 공개 중인 연결과 승인 스냅샷을 대조하되 새 스키마와 커넥터는 이번 수집에만 사용한다. */
@Service
class RevisionCollections {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final JobLedger ledger;
  private final int window;

  RevisionCollections(
      JdbcClient db,
      ObjectMapper json,
      JobLedger ledger,
      @Value("${weavo.collection.start-window-seconds:600}") int window) {
    if (window < 1) throw new IllegalArgumentException("Collection start window must be positive");
    this.db = db;
    this.json = json;
    this.ledger = ledger;
    this.window = window;
  }

  private record Target(UUID link, UUID source, int navigationRevision, JsonNode navigation) {}

  @Transactional(propagation = Propagation.MANDATORY)
  void enqueue(
      UUID project,
      UUID analysis,
      UUID change,
      JsonNode candidate,
      JsonNode begin,
      JsonNode schema) {
    var configs = approved(candidate, begin, schema);
    var groups = new LinkedHashMap<UUID, List<Target>>();
    var targets =
        db.sql(
                """
                SELECT s.project_source_id,sh.source_id,sh.navigation_revision,sh.list_navigation_rules
                FROM project_source s JOIN shared_source sh USING(source_id)
                WHERE s.project_id=? AND s.status='ACTIVE' AND sh.status='ACTIVE'
                ORDER BY sh.source_id,s.project_source_id FOR UPDATE OF sh,s
                """)
            .param(project)
            .query((r, n) ->
                new Target(
                    r.getObject(1, UUID.class),
                    r.getObject(2, UUID.class),
                    r.getInt(3),
                    json.readTree(r.getString(4))))
            .list();
    if (targets.size() != configs.size())
      throw new IllegalStateException("Active revision targets changed");
    for (var target : targets) {
      var config = configs.get(target.link());
      if (config == null
          || !json.treeToValue(target.navigation(), Navigation.class)
              .hasSameSourceAs(json.treeToValue(config.get("navigation"), Navigation.class)))
        throw new IllegalStateException("Revision source mapping changed");
      groups.computeIfAbsent(target.source(), k -> new ArrayList<>()).add(target);
    }
    // 진행 중인 수집·적재가 있으면 준비 결과 채택까지 롤백하고 재전달을 기다린다.
    if (db.sql(
            """
            SELECT EXISTS (
              SELECT 1 FROM job c LEFT JOIN job i ON i.parent_job_id=c.job_id
                AND i.job_type='INGESTION' AND i.status IN ('QUEUED','RUNNING')
              WHERE c.job_type='COLLECTION' AND c.source_id IN (:sources)
                AND (c.status IN ('QUEUED','RUNNING') OR i.job_id IS NOT NULL))
            """)
        .param("sources", groups.keySet())
        .query(Boolean.class)
        .single()) throw new IllegalStateException("Shared source still in use");

    int version = begin.get("target_schema_version").intValue();
    for (var group : groups.values()) {
      var first = group.getFirst();
      var payload =
          json.createObjectNode()
              .put("source_id", first.source().toString())
              .put("execution_reason", "REVISION")
              .put("max_duration_seconds", 300)
              .put("navigation_revision", first.navigationRevision());
      payload.set("navigation", first.navigation());
      var projects = payload.putArray("projects");
      for (var target : group) {
        var config = configs.get(target.link());
        var item =
            projects
                .addObject()
                .put("project_id", project.toString())
                .put("project_source_id", target.link().toString())
                .put("schema_version", version)
                .put("collection_mode", "FULL");
        item.set("connector_revision", config.get("connector_revision"));
        item.set("schema", schema);
        item.set("field_connectors", config.get("field_connectors"));
        item.putArray("latest_records");
      }
      var job = UUID.randomUUID();
      var now = db.sql("SELECT clock_timestamp()").query(Timestamp.class).single().toInstant();
      ledger.enqueue(
          project,
          first.source(),
          analysis,
          new CommandEnvelope<>(
              1,
              "collection.execute",
              job.toString(),
              change.toString(),
              now.toString(),
              now.plusSeconds(window).toString(),
              payload));
      for (var target : group) {
        db.sql(
                "INSERT INTO job_project_result(job_id,project_source_id,status) VALUES(?,?,'QUEUED')")
            .params(job, target.link())
            .update();
        db.sql(
                """
                INSERT INTO job_execution_link(request_job_id,collection_job_id,project_source_id,status)
                VALUES(?,?,?,'QUEUED')
                """)
            .params(change, job, target.link())
            .update();
      }
    }
  }

  private static Map<UUID, JsonNode> approved(JsonNode candidate, JsonNode begin, JsonNode schema) {
    var ids = new HashSet<UUID>();
    for (var id : begin.path("target_project_source_ids"))
      if (!ids.add(UUID.fromString(id.stringValue())))
        throw new IllegalStateException("Duplicate revision target");
    if (ids.isEmpty()
        || ids.size() != candidate.path("source_configs").size()
        || ids.size() != begin.path("target_connector_revisions").size()
        || !candidate.path("excluded_project_source_ids").isEmpty())
      throw new IllegalStateException("Revision requires the full set of approved sources");
    var fields = new HashSet<String>();
    for (var field : schema.get("fields")) fields.add(field.get("field_id").stringValue());
    var configs = new HashMap<UUID, JsonNode>();
    for (var config : candidate.get("source_configs")) {
      var link = UUID.fromString(config.get("project_source_id").stringValue());
      var connectors = config.get("field_connectors");
      MessageValidation.fieldConnectors(connectors, "$.field_connectors");
      var remaining = new HashSet<>(fields);
      for (var connector : connectors)
        if (!remaining.remove(connector.get("field_id").stringValue()))
          throw new IllegalStateException("Unexpected revision field connector");
      if (!remaining.isEmpty() || configs.put(link, config) != null)
        throw new IllegalStateException("Incomplete revision source configuration");
    }
    for (var target : begin.get("target_connector_revisions")) {
      var link = UUID.fromString(target.get("project_source_id").stringValue());
      var revision = target.path("connector_revision");
      if (!ids.remove(link)
          || !configs.containsKey(link)
          || !begin.get("target_schema_version").equals(target.get("schema_version"))
          || !revision.isIntegralNumber()
          || !revision.canConvertToInt()
          || revision.intValue() < 1
          || !revision.equals(configs.get(link).get("connector_revision")))
        throw new IllegalStateException("Revision does not match the approved connectors");
    }
    return configs;
  }
}
