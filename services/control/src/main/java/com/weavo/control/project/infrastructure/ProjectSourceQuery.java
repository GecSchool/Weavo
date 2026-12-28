package com.weavo.control.project.infrastructure;

import com.weavo.control.project.application.ProjectDetails.Issue;
import com.weavo.control.project.application.ProjectDetails.Recheck;
import com.weavo.control.project.application.ProjectDetails.Source;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ProjectSourceQuery {
  private final JdbcClient jdbc;

  public ProjectSourceQuery(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  // A shared collection has one result per project source. Manual request jobs are not collections.
  public List<Source> forProject(UUID projectId) {
    return jdbc.sql(
            """
            SELECT s.*, c.duration_ms, c.list_item_count,
                   CASE WHEN i.job_id IS NULL THEN c.normal_extracted_record_count
                        ELSE i.normal_extracted_record_count END AS extracted,
                   problem.code, problem.recheck_allowed, pending.job_id, pending.analysis_id
            FROM project_source s
            LEFT JOIN LATERAL (
                SELECT r.* FROM job_project_result r JOIN job j USING (job_id)
                WHERE r.project_source_id=s.project_source_id AND j.job_type='COLLECTION'
                ORDER BY j.created_at DESC, j.job_id DESC LIMIT 1
            ) c ON true
            LEFT JOIN LATERAL (
                SELECT r.* FROM job_project_result r JOIN job j USING (job_id)
                WHERE j.parent_job_id=c.job_id AND j.job_type='INGESTION'
                    AND r.project_source_id=s.project_source_id
                ORDER BY j.created_at DESC, j.job_id DESC LIMIT 1
            ) i ON true
            LEFT JOIN LATERAL (
                SELECT code, recheck_allowed FROM source_issue
                WHERE project_source_id=s.project_source_id AND project_id=s.project_id AND resolved_at IS NULL
                ORDER BY occurred_at DESC, issue_id DESC LIMIT 1
            ) problem ON true
            LEFT JOIN LATERAL (
                SELECT j.job_id, j.analysis_id FROM job j
                JOIN job_project_result r USING (job_id)
                JOIN analysis a ON a.analysis_id=j.analysis_id
                WHERE r.project_source_id=s.project_source_id AND a.mode='RECHECK_SOURCE'
                    AND a.project_id=s.project_id AND j.job_type='ANALYSIS'
                    AND (j.completed_at IS NULL OR EXISTS (SELECT 1 FROM approved_change c
                        WHERE c.analysis_id=a.analysis_id AND c.project_id=s.project_id AND c.end_confirmed_at IS NULL)
                    OR EXISTS(SELECT 1 FROM job child WHERE child.parent_job_id=j.job_id
                      AND child.project_id=j.project_id AND child.job_type='MANUAL' AND child.completed_at IS NULL))
                ORDER BY j.created_at DESC, j.job_id DESC LIMIT 1
            ) pending ON true
            WHERE s.project_id=:projectId AND s.status NOT IN ('DELETED','CANCELLED')
            ORDER BY s.project_source_id
            """)
        .param("projectId", projectId)
        .query((row, index) -> source(row))
        .list();
  }

  private static Source source(ResultSet row) throws SQLException {
    String code = row.getString("code");
    UUID job = row.getObject("job_id", UUID.class);
    return new Source(
        row.getObject("project_source_id", UUID.class),
        row.getString("submitted_list_url"),
        row.getString("status"),
        instant(row, "last_success_at"),
        instant(row, "next_scheduled_at"),
        row.getObject("duration_ms", Long.class),
        row.getObject("list_item_count", Integer.class),
        row.getObject("extracted", Integer.class),
        code == null ? null : new Issue(code, row.getBoolean("recheck_allowed")),
        job == null ? null : new Recheck(job, row.getObject("analysis_id", UUID.class)));
  }

  private static Instant instant(ResultSet row, String name) throws SQLException {
    var timestamp = row.getObject(name, OffsetDateTime.class);
    return timestamp == null ? null : timestamp.toInstant();
  }
}
