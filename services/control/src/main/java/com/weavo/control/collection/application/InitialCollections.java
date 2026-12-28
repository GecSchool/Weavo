package com.weavo.control.collection.application;

import com.weavo.control.job.application.JobLedger;
import com.weavo.siteaccess.rule.Navigation;
import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class InitialCollections {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final JobLedger ledger;
  private final int window;

  public InitialCollections(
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

  private record Target(
      int version,
      UUID link,
      UUID source,
      int revision,
      int navigationRevision,
      JsonNode navigation,
      JsonNode config) {}

  @Transactional(propagation = Propagation.MANDATORY)
  public void enqueue(
      UUID project,
      UUID analysis,
      UUID change,
      JsonNode candidate,
      JsonNode schema,
      JsonNode begin) {
    // Only the connections included in BEGIN_CHANGE may participate in this first collection.
    var ids = new HashSet<UUID>();
    var collectionTargets =
        begin.path("change_type").asText("").equals("SOURCE_CHANGE")
            ? begin.path("add_project_source_ids")
            : begin.path("target_project_source_ids");
    for (var id : collectionTargets) ids.add(UUID.fromString(id.stringValue()));
    if (ids.isEmpty()
        || ids.size() != collectionTargets.size()
        || ids.size() != begin.path("target_connector_revisions").size())
      throw new IllegalStateException("Invalid initial collection targets");

    var groups = new LinkedHashMap<UUID, List<Target>>();
    for (var target : targets(project, candidate, begin)) {
      if (!ids.remove(target.link())
          || !json.treeToValue(target.navigation(), Navigation.class)
              .hasSameSourceAs(
                  json.treeToValue(target.config().get("navigation"), Navigation.class)))
        throw new IllegalStateException("Initial source mapping has changed");
      groups.computeIfAbsent(target.source(), key -> new ArrayList<>()).add(target);
    }
    if (!ids.isEmpty()) throw new IllegalStateException("Missing initial collection target");

    // Recheck after acquiring the shared source locks. A busy source must finish ingestion first.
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

    for (var group : groups.values()) enqueueSource(project, analysis, change, schema, group);
  }

  private List<Target> targets(UUID project, JsonNode candidate, JsonNode begin) {
    return db.sql(
            """
            SELECT p.project_source_id,s.source_id,p.connector_revision,s.navigation_revision,
                   s.list_navigation_rules::text,c.config::text
            FROM project_source p JOIN shared_source s USING (source_id)
            JOIN jsonb_to_recordset(CAST(? AS jsonb))
              AS r(project_source_id uuid,schema_version int,connector_revision int)
              ON r.project_source_id=p.project_source_id AND r.connector_revision=p.connector_revision
            JOIN jsonb_array_elements(CAST(? AS jsonb)) c(config)
              ON c.config->>'project_source_id'=p.project_source_id::text
              AND (c.config->>'connector_revision')::int=p.connector_revision
            WHERE p.project_id=? AND p.status='APPLYING' AND s.status='ACTIVE' AND r.schema_version=?
            ORDER BY s.source_id,p.project_source_id FOR UPDATE OF s,p
            """)
        .params(
            begin.get("target_connector_revisions").toString(),
            candidate.get("source_configs").toString(),
            project,
            begin.path("target_schema_version").intValue())
        .query((row, n) ->
            new Target(
                begin.path("target_schema_version").intValue(),
                row.getObject(1, UUID.class),
                row.getObject(2, UUID.class),
                row.getInt(3),
                row.getInt(4),
                json.readTree(row.getString(5)),
                json.readTree(row.getString(6))))
        .list();
  }

  private void enqueueSource(
      UUID project, UUID analysis, UUID change, JsonNode schema, List<Target> group) {
    var first = group.getFirst();
    var payload =
        json.createObjectNode()
            .put("source_id", first.source().toString())
            .put("execution_reason", "INITIAL")
            .put("max_duration_seconds", 600)
            .put("navigation_revision", first.navigationRevision());
    payload.set("navigation", first.navigation());
    var projects = payload.putArray("projects");
    for (var target : group) {
      var item =
          projects
              .addObject()
              .put("project_id", project.toString())
              .put("project_source_id", target.link().toString())
              .put("schema_version", target.version())
              .put("connector_revision", target.revision())
              .put("collection_mode", "FULL");
      item.set("schema", schema);
      item.set("field_connectors", target.config().get("field_connectors"));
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
              "INSERT INTO job_project_result(job_id,project_source_id,status) VALUES (?,?,'QUEUED')")
          .params(job, target.link())
          .update();
      db.sql(
              "INSERT INTO job_execution_link(request_job_id,collection_job_id,project_source_id,status) VALUES (?,?,?,'QUEUED')")
          .params(change, job, target.link())
          .update();
    }
  }
}
