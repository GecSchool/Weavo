package com.weavo.control.analysis.application;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Repository
class ProjectSchemaReviews {
  private final JdbcClient db;
  private final ObjectMapper json;

  ProjectSchemaReviews(JdbcClient db, ObjectMapper json) {
    this.db = db;
    this.json = json;
  }

  private static final String MARKED =
      """
      FROM job j JOIN source_repair d ON d.analysis_job_id=j.job_id AND d.project_source_id IS NULL
      JOIN analysis a ON a.analysis_id=j.analysis_id AND a.mode='REPAIR_NAVIGATION'
      JOIN source_validation v ON v.analysis_id=a.analysis_id AND v.result_job_id=j.job_id
      JOIN project_source ps ON ps.project_source_id=v.project_source_id AND ps.source_id=d.source_id
      WHERE j.job_id=:job AND ps.project_id=:project AND j.status='FAILED' AND d.status='PROJECT_REVIEW'
        AND j.accepted_event_id IS NOT NULL AND v.result_attempt_id=j.active_attempt_id
        AND v.validation_status='FAILED' AND v.sample_ref IS NOT NULL
        AND v.result_error->>'code'='PROJECT_SCHEMA_REVIEW_REQUIRED'
      """;

  boolean marked(UUID project, UUID job) {
    return db.sql("SELECT EXISTS(SELECT 1 " + MARKED + ")")
        .param("job", job)
        .param("project", project)
        .query(Boolean.class)
        .single();
  }

  boolean current(UUID project, UUID job, JsonNode published, JsonNode sources) {
    // Validate the issue for the marked connection. The shared repair may have been opened by
    // another project.
    var marks =
        db.sql(
                """
                SELECT v.project_source_id,d.navigation_revision,d.collection_job_id,d.source_job_id,
                  (SELECT b FROM outbox o CROSS JOIN LATERAL jsonb_array_elements(o.payload->'payload'->'recovery_baselines') b
                   WHERE o.job_id=j.job_id AND o.message_type='analysis.execute' AND b->>'project_source_id'=ps.project_source_id::text
                     AND b->>'project_id'=ps.project_id::text)
                """
                    + MARKED
                    + " FOR SHARE OF d,ps")
            .param("job", job)
            .param("project", project)
            .query((r, n) -> {
              String id = r.getString(1);
              var source = sources.path(id);
              var saved = r.getString(5);
              if (saved == null || source.isMissingNode()) return false;
              var base = json.readTree(saved);
              if (source.path("navigation_revision").asInt() != r.getInt(2)
                  || !base.path("connector_revision").equals(source.path("connector_revision"))
                  || !base.path("schema_version").equals(published.path("schema_version"))
                  || !CandidatePatch.index(base.path("schema").path("fields"), "field_id")
                      .equals(
                          CandidatePatch.index(published.path("schema").path("fields"), "field_id"))
                  || !CandidatePatch.index(base.path("field_connectors"), "field_id")
                      .equals(CandidatePatch.index(source.path("field_connectors"), "field_id")))
                return false;
              return !db.sql(
                      """
                      SELECT issue_id FROM source_issue WHERE project_id=? AND project_source_id=?
                        AND resolved_at IS NULL AND evidence->>'collection_job_id'=? AND evidence->>'source_job_id'=?
                      FOR SHARE
                      """)
                  .params(project, UUID.fromString(id), r.getString(3), r.getString(4))
                  .query(UUID.class)
                  .list()
                  .isEmpty();
            })
            .list();
    return !marks.isEmpty() && !marks.contains(false);
  }

  InitialAnalysisService.Result replay(UUID project, UUID job, Set<UUID> requested) {
    return db.sql(
            """
            SELECT b.analysis_id,b.start_job_id,b.active_sources FROM project_schema_review_candidate c
            JOIN revision_candidate_baseline b USING(analysis_id) WHERE c.project_id=? AND c.review_job_id=?
            """)
        .params(project, job)
        .query((r, n) -> {
          var sources = json.readTree(r.getString(3));
          if (sources.size() != requested.size()
              || requested.stream().anyMatch(id -> !sources.has(id.toString())))
            return (InitialAnalysisService.Result) InitialAnalysisService.Rejection.INVALID_SOURCES;
          return new InitialAnalysisService.Accepted(
              r.getObject(1, UUID.class), r.getObject(2, UUID.class));
        })
        .optional()
        .orElse(null);
  }

  void link(UUID project, UUID job, UUID analysis) {
    db.sql(
            "INSERT INTO project_schema_review_candidate(project_id,review_job_id,analysis_id) VALUES(?,?,?)")
        .params(project, job, analysis)
        .update();
  }

  Optional<UUID> origin(UUID analysis) {
    return db.sql("SELECT review_job_id FROM project_schema_review_candidate WHERE analysis_id=?")
        .param(analysis)
        .query(UUID.class)
        .optional();
  }
}
