package com.weavo.control.collection.application;

import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
class PreparedCollectionResume {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final DatasetCommands commands;

  PreparedCollectionResume(JdbcClient db, ObjectMapper json, DatasetCommands commands) {
    this.db = db;
    this.json = json;
    this.commands = commands;
  }

  void begin(UUID project, UUID previous) {
    var candidate =
        db.sql("SELECT candidate_settings::text FROM approved_change WHERE change_job_id=?")
            .param(previous)
            .query(String.class)
            .single();
    var approved = json.readTree(candidate);
    var retained =
        db.sql(
                """
                SELECT project_source_id,connector_revision FROM project_source
                WHERE project_id=? AND status IN ('NEEDS_REVIEW','APPLYING') AND source_id IS NOT NULL
                ORDER BY project_source_id FOR UPDATE
                """)
            .param(project)
            .query((r, n) -> Map.entry(r.getString(1), r.getInt(2)))
            .list();
    if (retained.isEmpty()) return;
    var ids = new LinkedHashMap<String, Integer>();
    retained.forEach(e -> ids.put(e.getKey(), e.getValue()));
    var settings = json.createObjectNode();
    settings.set("schema", approved.get("schema"));
    var configs = settings.putArray("source_configs");
    for (var row : approved.path("source_configs"))
      if (ids.containsKey(row.path("project_source_id").stringValue())) configs.add(row);
    if (configs.size() != ids.size())
      throw new IllegalStateException("Missing approved source connector");
    settings.putArray("candidate_mappings");
    settings.putArray("excluded_project_source_ids");

    var samples = json.createArrayNode();
    var available =
        db.sql(
                """
                SELECT DISTINCT ON (ref->>'project_source_id') ref::text FROM approved_change a JOIN job j ON j.job_id=a.change_job_id
                CROSS JOIN LATERAL jsonb_array_elements(a.approved_samples) ref
                WHERE a.project_id=? ORDER BY ref->>'project_source_id',j.started_at DESC,j.job_id DESC
                """)
            .param(project)
            .query(String.class)
            .list();
    for (String row : available) {
      JsonNode ref = json.readTree(row);
      if (ids.containsKey(ref.get("project_source_id").stringValue())) samples.add(ref);
    }
    var analysis = UUID.randomUUID();
    var change = UUID.randomUUID();
    db.sql(
            """
            INSERT INTO analysis(analysis_id,project_id,mode,current_revision,candidate_settings,status)
            VALUES(?,?,'INITIAL',1,CAST(? AS jsonb),'APPROVED')
            """)
        .params(analysis, project, settings.toString())
        .update();
    db.sql(
            """
            INSERT INTO job(job_id,project_id,analysis_id,job_type,status,started_at)
            VALUES(?,?,?,'CHANGE','RUNNING',clock_timestamp())
            """)
        .params(change, project, analysis)
        .update();
    db.sql(
            """
            INSERT INTO approved_change(change_job_id,project_id,analysis_id,candidate_revision,candidate_settings,approved_samples)
            VALUES(?,?,?,1,CAST(? AS jsonb),CAST(? AS jsonb))
            """)
        .params(change, project, analysis, settings.toString(), samples.toString())
        .update();
    var payload =
        json.createObjectNode()
            .put("project_id", project.toString())
            .put("change_job_id", change.toString())
            .put("operation", "BEGIN_CHANGE")
            .put("change_type", "INITIAL")
            .putNull("expected_schema_version")
            .put("target_schema_version", 1);
    var targets = payload.putArray("target_project_source_ids");
    var revisions = payload.putArray("target_connector_revisions");
    ids.forEach((link, revision) -> {
      targets.add(link);
      revisions
          .addObject()
          .put("project_source_id", link)
          .put("schema_version", 1)
          .put("connector_revision", revision);
    });
    payload.putArray("add_project_source_ids");
    payload.putArray("delete_project_source_ids");
    db.sql(
            "UPDATE project_source SET status='APPLYING' WHERE project_id=:project AND project_source_id IN (:links)")
        .param("project", project)
        .param("links", ids.keySet().stream().map(UUID::fromString).toList())
        .update();
    commands.enqueue(project, analysis, change, payload);
    db.sql(
            "UPDATE project SET status='APPLYING',current_analysis_id=?,current_job_id=? WHERE project_id=?")
        .params(analysis, change, project)
        .update();
  }
}
