package com.weavo.ingestion.query;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class DeletionPreviewQuery {
  private final JdbcClient db;

  public DeletionPreviewQuery(JdbcClient db) {
    this.db = db;
  }

  /** 사용자가 잃게 될 공개 레코드 수. 준비 중인 행은 세지 않으며 아무것도 삭제하지 않는다. */
  public long find(UUID project, UUID source) {
    return db.sql(
            """
            SELECT count(*) FROM record r
            JOIN project_data_state p ON p.project_id = r.project_id
              AND p.active_schema_version = r.schema_version
            WHERE r.project_id = ? AND r.project_source_id = ? AND r.prepare_job_id IS NULL
            """)
        .params(project, source)
        .query(Long.class)
        .single();
  }
}
