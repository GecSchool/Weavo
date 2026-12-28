package com.weavo.control.analysis.application;

import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
public class AnalysisCandidateQuery {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final AnalysisSamples samples;
  private final SourceRemovalPreview removals;

  public AnalysisCandidateQuery(
      JdbcClient db, ObjectMapper json, AnalysisSamples samples, SourceRemovalPreview removals) {
    this.db = db;
    this.json = json;
    this.samples = samples;
    this.removals = removals;
  }

  private record Snapshot(
      String status,
      int revision,
      Integer count,
      JsonNode candidate,
      JsonNode sources,
      boolean previousChangePending,
      String mode,
      JsonNode baseline) {}

  public Optional<ObjectNode> find(UUID owner, UUID project, UUID analysis) {
    var found =
        db.sql(
                """
                SELECT CASE WHEN a.status='RUNNING' AND j.status='FAILED' THEN 'FAILED' ELSE a.status END status,
                  a.current_revision,a.recommendation_sample_count,a.candidate_settings::text,
                  coalesce((SELECT jsonb_agg(to_jsonb(v) ORDER BY v.project_source_id) FROM source_validation v
                    WHERE v.analysis_id=a.analysis_id AND v.candidate_revision=a.current_revision),'[]')::text,
                  EXISTS (SELECT 1 FROM approved_change ac WHERE ac.project_id=a.project_id AND ac.analysis_id<>a.analysis_id AND ac.end_confirmed_at IS NULL),CASE WHEN a.mode='REPAIR_CONNECTOR' THEN 'SCHEMA_REVISION' ELSE a.mode END,b.active_sources::text
                FROM analysis a JOIN project p USING(project_id) LEFT JOIN revision_candidate_baseline b USING(analysis_id) LEFT JOIN job j ON j.job_id=p.current_job_id AND j.analysis_id=a.analysis_id
                WHERE a.analysis_id=? AND a.project_id=? AND p.owner_id=? AND p.status NOT IN ('DELETING','DELETE_FAILED') AND (a.mode IN ('INITIAL','SCHEMA_REVISION','SOURCE_ATTACHMENT') OR (a.mode='REPAIR_CONNECTOR' AND EXISTS(SELECT 1 FROM job r JOIN source_repair d ON d.analysis_job_id=r.job_id WHERE r.analysis_id=a.analysis_id AND d.status='APPROVAL_REQUIRED')))
                """)
            .params(analysis, project, owner)
            .query((rs, n) ->
                new Snapshot(
                    rs.getString(1),
                    rs.getInt(2),
                    rs.getObject(3, Integer.class),
                    rs.getString(4) == null ? json.nullNode() : json.readTree(rs.getString(4)),
                    json.readTree(rs.getString(5)),
                    rs.getBoolean(6),
                    rs.getString(7),
                    rs.getString(8) == null ? null : json.readTree(rs.getString(8))))
            .optional();
    return found.map(s -> projectView(project, analysis, s));
  }

  private ObjectNode projectView(UUID project, UUID analysis, Snapshot s) {
    var view =
        json.createObjectNode()
            .put("analysis_id", analysis.toString())
            .put("mode", s.mode.toLowerCase(Locale.ROOT))
            .put("status", s.status)
            .put("candidate_revision", s.revision);
    view.put("recommendation_sample_count", s.count);
    if (s.previousChangePending)
      view.putObject("approval_block").put("code", "PREVIOUS_CHANGE_PENDING");
    else view.putNull("approval_block");
    view.set(
        "source_removal_preview",
        removals.view(project, analysis, s.revision, s.sources.isEmpty()));
    var fieldIds = new HashSet<String>();
    if (s.candidate.isNull()) view.putNull("candidate");
    else {
      var candidate = view.putObject("candidate");
      var fields = candidate.putArray("fields");
      for (var f : s.candidate.get("schema").get("fields")) {
        fields.add(
            ((ObjectNode) f)
                .deepCopy()
                .retain(
                    "field_id",
                    "api_name",
                    "display_name",
                    "description",
                    "display_order",
                    "type",
                    "nullable",
                    "recommendation_reason"));
        fieldIds.add(f.get("field_id").stringValue());
      }
      if (s.baseline != null) {
        var changes =
            view.putObject("rule_changes").put("revision", s.revision).putArray("entries");
        for (var config : s.candidate.get("source_configs")) {
          var id = config.get("project_source_id").asString();
          var original = s.baseline.path(id);
          if (!original.path("navigation").equals(config.path("navigation")))
            changes
                .addObject()
                .put("project_source_id", id)
                .putNull("field_id")
                .put("kind", "UPDATED");
          Map<String, ObjectNode> before =
              original.isMissingNode()
                  ? Map.of()
                  : CandidatePatch.index(original.path("field_connectors"), "field_id");
          var after = CandidatePatch.index(config.path("field_connectors"), "field_id");
          var ids = new TreeSet<>(before.keySet());
          ids.addAll(after.keySet());
          for (var field : ids) {
            if (Objects.equals(before.get(field), after.get(field))) continue;
            String kind =
                !after.containsKey(field)
                    ? "REMOVED"
                    : before.containsKey(field) ? "UPDATED" : "ADDED";
            changes
                .addObject()
                .put("project_source_id", id)
                .put("field_id", field)
                .put("kind", kind);
          }
        }
      }
      candidate.set("source_rules", s.candidate.get("source_configs"));
      candidate.set("excluded_project_source_ids", s.candidate.get("excluded_project_source_ids"));
    }
    var rows = view.putArray("sources");
    boolean pending = false;
    boolean passed = !s.sources.isEmpty() || !view.path("source_removal_preview").isNull();
    for (var r : s.sources) {
      String source = r.get("project_source_id").stringValue(),
          validation = r.get("validation_status").stringValue();
      boolean excluded =
          s.candidate
              .path("excluded_project_source_ids")
              .valueStream()
              .anyMatch(n -> source.equals(n.stringValue()));
      pending |= !excluded && "PENDING".equals(validation);
      passed &= excluded || "PASSED".equals(validation);
      var row = rows.addObject().put("project_source_id", source);
      row.set("status", r.get("result_status"));
      row.set("sample_revision", r.get("sample_revision"));
      row.put("validation_revision", r.get("candidate_revision").intValue());
      row.set("error", r.get("result_error"));
      if (r.get("sample_ref").isNull()) row.putArray("samples");
      else {
        var scope =
            new AnalysisSamples.Scope(
                project.toString(),
                analysis.toString(),
                source,
                r.get("result_job_id").stringValue(),
                r.get("result_attempt_id").stringValue(),
                r.get("sample_revision").intValue());
        row.set(
            "samples",
            samples.read(
                scope,
                r.get("sample_ref"),
                excluded ? Set.of() : fieldIds,
                !excluded && "PASSED".equals(validation)));
      }
    }
    view.put(
        "validation_status",
        switch (s.status) {
          case "RUNNING" -> "PENDING";
          case "READY" -> pending ? "PENDING" : passed ? "PASSED" : "FAILED";
          default -> "FAILED";
        });
    return view;
  }
}
