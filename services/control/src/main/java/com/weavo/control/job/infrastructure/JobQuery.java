package com.weavo.control.job.infrastructure;

import com.weavo.control.job.application.JobDetails;
import com.weavo.control.job.application.JobDetails.Change;
import com.weavo.control.job.application.JobDetails.Source;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

@Repository
public class JobQuery {
  private final JdbcClient db;
  private final ObjectMapper json;

  public JobQuery(JdbcClient db, ObjectMapper json) {
    this.db = db;
    this.json = json;
  }

  public boolean belongsTo(UUID project, UUID link) {
    return db.sql(
            "SELECT EXISTS(SELECT 1 FROM project_source WHERE project_id=? AND project_source_id=?)")
        .params(project, link)
        .query(Boolean.class)
        .single();
  }

  // 공유 수집의 접근 권한은 해당 프로젝트의 참여 결과 행으로 확인한다.
  private static final String VISIBLE =
      """
      SELECT j.job_id,j.job_type,j.status,j.created_at FROM job j
      WHERE ((j.job_type='COLLECTION' AND EXISTS (
          SELECT 1 FROM job_project_result r JOIN project_source s USING(project_source_id)
          WHERE r.job_id=j.job_id AND s.project_id=:project
            AND (CAST(:link AS uuid) IS NULL OR s.project_source_id=:link)))
        OR (j.job_type='ANALYSIS' AND j.project_id IS NULL AND EXISTS (
          SELECT 1 FROM job_project_result r JOIN project_source s USING(project_source_id)
          WHERE r.job_id=j.job_id AND s.project_id=:project AND r.error->>'code'='PROJECT_SCHEMA_REVIEW_REQUIRED'
            AND (CAST(:link AS uuid) IS NULL OR s.project_source_id=:link)))
        OR (CAST(:link AS uuid) IS NULL AND j.job_type<>'COLLECTION' AND j.project_id=:project))
      """;

  private record Job(UUID id, String type, String status, Instant created) {}

  public List<JobDetails> list(UUID project, UUID link) {
    // 회차부터 제한한다. 결과 조인 후 5행으로 제한하면 한 회차에 속한 출처가 잘릴 수 있다.
    return db
        .sql(
            VISIBLE
                + """
                AND (j.job_type='COLLECTION' OR
                  (j.parent_job_id IS NULL AND j.job_type NOT IN ('INGESTION','SCHEMA_PREPARE','DATASET_APPLY')))
                ORDER BY j.created_at DESC,j.job_id DESC LIMIT 5
                """)
        .param("project", project)
        .param("link", link)
        .query(JobQuery::job)
        .list()
        .stream()
        .map(job -> details(project, link, job))
        .toList();
  }

  public Optional<JobDetails> find(UUID project, UUID job) {
    return db.sql(VISIBLE + " AND j.job_id=:job")
        .param("project", project)
        .param("link", (UUID) null)
        .param("job", job)
        .query(JobQuery::job)
        .optional()
        .map(row -> details(project, null, row));
  }

  private static Job job(ResultSet row, int index) throws SQLException {
    return new Job(
        row.getObject("job_id", UUID.class),
        row.getString("job_type"),
        row.getString("status"),
        instant(row, "created_at"));
  }

  private JobDetails details(UUID project, UUID link, Job job) {
    var results =
        db.sql(
                """
                WITH target AS (
                  SELECT r.project_source_id,r.job_id,false AS linked FROM job_project_result r
                    WHERE r.job_id=:job
                  UNION ALL
                  SELECT l.project_source_id,l.collection_job_id,true FROM job_execution_link l
                    WHERE l.request_job_id=:job
                )
                SELECT DISTINCT ON (s.project_source_id) s.project_source_id,s.last_success_at,s.next_scheduled_at,
                  r.duration_ms,r.list_item_count,
                  CASE WHEN r.can_ingest THEN
                    CASE WHEN i.status IS NULL OR i.status IN ('QUEUED','RUNNING') THEN 'RUNNING'
                         ELSE i.status END
                    ELSE r.status END AS result_status,
                  COALESCE(i.error,r.error)::text AS problem,
                  CASE WHEN r.can_ingest THEN
                    CASE WHEN i.status NOT IN ('QUEUED','RUNNING') THEN i.normal_extracted_record_count END
                    ELSE r.normal_extracted_record_count END AS extracted
                FROM target t JOIN project_source s USING(project_source_id)
                JOIN job c ON c.job_id=t.job_id
                JOIN job_project_result r ON r.job_id=t.job_id AND r.project_source_id=t.project_source_id
                LEFT JOIN job child ON child.job_id=r.ingestion_job_id AND child.parent_job_id=c.job_id
                     AND child.job_type='INGESTION' AND child.project_id=s.project_id
                LEFT JOIN job_project_result i ON i.job_id=child.job_id AND i.project_source_id=s.project_source_id
                WHERE s.project_id=:project AND (CAST(:link AS uuid) IS NULL OR s.project_source_id=:link)
                ORDER BY s.project_source_id,t.linked DESC,c.created_at DESC,c.job_id DESC
                """)
            .param("job", job.id())
            .param("project", project)
            .param("link", link)
            .query(this::source)
            .list();
    return new JobDetails(
        job.id(),
        job.type(),
        job.status(),
        job.created(),
        results,
        "CHANGE".equals(job.type()) ? approvedChange(project, job) : null);
  }

  private Source source(ResultSet row, int index) throws SQLException {
    var problem = row.getString("problem");
    return new Source(
        row.getObject("project_source_id", UUID.class),
        row.getString("result_status"),
        problem == null ? null : json.readTree(problem),
        instant(row, "last_success_at"),
        instant(row, "next_scheduled_at"),
        row.getObject("duration_ms", Long.class),
        row.getObject("list_item_count", Integer.class),
        row.getObject("extracted", Integer.class));
  }

  private static Instant instant(ResultSet row, String field) throws SQLException {
    var time = row.getObject(field, OffsetDateTime.class);
    return time == null ? null : time.toInstant();
  }

  // 교체가 전송된 뒤에는 버전을 추정하지 않고 Data가 회신한 공개 버전을 사용한다.
  private Change approvedChange(UUID project, Job job) {
    return db.sql(
            """
            SELECT x.mode,a.end_confirmed_at IS NOT NULL AS closed,
              (SELECT (j.ingestion_result->>'schema_version')::integer
               FROM revision_preparation v JOIN job j ON j.job_id=v.apply_job_id
               WHERE v.change_job_id=a.change_job_id AND j.accepted_event_id IS NOT NULL
                 AND j.parent_job_id=a.change_job_id) AS public_version,
              EXISTS (SELECT 1 FROM job_execution_link l WHERE l.request_job_id=a.change_job_id
                AND l.status='NEEDS_REVIEW') AS held,
              EXISTS (SELECT 1 FROM job i WHERE i.project_id=a.project_id AND i.job_type='INGESTION'
                AND i.accepted_event_id IS NOT NULL AND i.status='SUCCEEDED'
                AND i.ingestion_result->>'change_job_id'=a.change_job_id::text
                AND i.ingestion_result->>'mode'='APPEND' AND i.ingestion_result->>'schema_version'='1'
                AND (i.ingestion_result->>'normal_extracted_record_count')::bigint>0) AS published
            FROM approved_change a JOIN analysis x ON x.analysis_id=a.analysis_id AND x.project_id=a.project_id
            WHERE a.change_job_id=? AND a.project_id=? AND x.mode IN ('INITIAL','SCHEMA_REVISION')
            """)
        .params(job.id(), project)
        .query((row, n) -> {
          String state;
          if ("FAILED".equals(job.status()) || "CANCELLED".equals(job.status())) state = "FAILED";
          else if (row.getBoolean("closed")) state = "COMPLETED";
          else state = row.getBoolean("held") ? "HELD" : "APPLYING";
          if ("SCHEMA_REVISION".equals(row.getString("mode")))
            return new Change(
                "SCHEMA_REVISION", state, row.getObject("public_version", Integer.class), false);
          return new Change("INITIAL", state, row.getBoolean("published") ? 1 : null, false);
        })
        .optional()
        .orElse(null);
  }
}
