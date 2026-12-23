package com.weavo.control.collection.application;

import com.weavo.control.project.domain.Project;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ManualRequests {
  public sealed interface Result permits Accepted, Rejection {}

  public record Accepted(UUID jobId) implements Result {}

  public enum Rejection implements Result {
    PROJECT_NOT_FOUND,
    PROJECT_SOURCE_NOT_FOUND,
    NO_ACTIVE_SOURCES
  }

  private record Target(UUID link, UUID source) {}

  private final JdbcClient db;
  private final ManualExecution execution;

  public ManualRequests(JdbcClient db, ManualExecution execution) {
    this.db = db;
    this.execution = execution;
  }

  @Transactional
  public Result request(UUID owner, UUID project, UUID link) {
    var owned =
        db.sql("SELECT status FROM project WHERE project_id=? AND owner_id=? FOR SHARE")
            .params(project, owner)
            .query(String.class)
            .optional()
            .filter(Project::isAccessible);
    if (owned.isEmpty()) return Rejection.PROJECT_NOT_FOUND;

    var targets =
        db.sql(
                """
                SELECT p.project_source_id,p.source_id
                FROM project_source p JOIN shared_source s USING(source_id)
                WHERE p.project_id=:project AND p.status='ACTIVE' AND s.status='ACTIVE'
                  AND (CAST(:link AS uuid) IS NULL OR p.project_source_id=:link)
                ORDER BY p.source_id,p.project_source_id
                FOR SHARE OF p
                """)
            .param("project", project)
            .param("link", link)
            .query((r, n) -> new Target(r.getObject(1, UUID.class), r.getObject(2, UUID.class)))
            .list();
    if (targets.isEmpty()) {
      return link == null ? Rejection.NO_ACTIVE_SOURCES : Rejection.PROJECT_SOURCE_NOT_FOUND;
    }

    var job = UUID.randomUUID();
    db.sql(
            """
            INSERT INTO job(job_id,project_id,job_type,status,started_at)
            VALUES(?,?,'MANUAL','RUNNING',clock_timestamp())
            """)
        .params(job, project)
        .update();
    for (var target : targets) {
      db.sql("INSERT INTO job_project_result(job_id,project_source_id,status) VALUES(?,?,'QUEUED')")
          .params(job, target.link())
          .update();
    }
    // 전체 대상을 먼저 기록한 뒤 공유 출처 잠금을 항상 같은 순서로 획득한다.
    targets.stream().map(Target::source).distinct().forEachOrdered(execution::joinRunning);
    return new Accepted(job);
  }
}
