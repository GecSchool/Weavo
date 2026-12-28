package com.weavo.control.project.application;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class ArtifactRetirements {
  private final JdbcClient db;
  private final ObjectMapper json;

  public ArtifactRetirements(JdbcClient db, ObjectMapper json) {
    this.db = db;
    this.json = json;
  }

  void project(UUID project, UUID cleanup) {
    db.sql(
            """
            INSERT INTO project_artifact_cleanup(cleanup_job_id,scope_id,kind,removed_links)
            SELECT ?,a.analysis_id,'ANALYSIS','[]'::jsonb FROM analysis a WHERE a.project_id=?
            ON CONFLICT DO NOTHING
            """)
        .params(cleanup, project)
        .update();
    var links =
        db.sql("SELECT project_source_id FROM project_source WHERE project_id=?")
            .param(project)
            .query(UUID.class)
            .list();
    sources(links, cleanup);
  }

  public void sources(List<UUID> links, UUID cleanup) {
    if (links.isEmpty()) return;
    db.sql(
            """
            INSERT INTO project_artifact_cleanup(cleanup_job_id,scope_id,kind,removed_links)
            SELECT :cleanup,j.job_id,'COLLECTION',CAST(:links AS jsonb)
            FROM job j WHERE j.job_type='COLLECTION' AND EXISTS (
              SELECT 1 FROM job_project_result r WHERE r.job_id=j.job_id AND r.project_source_id IN (:ids))
            ON CONFLICT DO NOTHING
            """)
        .param("cleanup", cleanup)
        .param("links", json.writeValueAsString(links))
        .param("ids", links)
        .update();
    db.sql(
            """
            INSERT INTO project_artifact_cleanup(cleanup_job_id,scope_id,kind,removed_links)
            SELECT :cleanup,a.analysis_id,'ANALYSIS',CAST(:links AS jsonb)
            FROM analysis a WHERE a.project_id IS NULL AND (
              EXISTS (SELECT 1 FROM source_validation v
                WHERE v.analysis_id=a.analysis_id AND v.project_source_id IN (:ids))
              OR EXISTS (SELECT 1 FROM job j JOIN job_project_result r USING(job_id)
                WHERE j.analysis_id=a.analysis_id AND r.project_source_id IN (:ids)))
            ON CONFLICT DO NOTHING
            """)
        .param("cleanup", cleanup)
        .param("links", json.writeValueAsString(links))
        .param("ids", links)
        .update();
  }
}
