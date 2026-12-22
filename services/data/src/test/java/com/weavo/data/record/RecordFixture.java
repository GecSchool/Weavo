package com.weavo.data.record;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Ingestion이 남기는 공개·준비 상태를 테스트 DB에 만든다. */
public final class RecordFixture {
  public static final Instant COLLECTED = Instant.parse("2026-12-01T03:04:05Z");

  private final JdbcClient db;

  public RecordFixture(JdbcClient db) {
    this.db = db;
  }

  /** 필드 하나를 가진 v1을 공개한다. */
  public UUID publish() {
    var project = UUID.randomUUID();
    publish(project);
    return project;
  }

  /** title 필드의 ID를 반환한다. */
  public UUID publish(UUID project) {
    activate(project, 1);
    schema(project, 1);
    return field(project, 1, 0, "title", "string");
  }

  public void activate(UUID project, Integer version) {
    db.sql(
            """
            INSERT INTO project_data_state(project_id, active_schema_version, schema_metadata_revision, write_state)
            VALUES (:project, :version, CASE WHEN :version::integer IS NULL THEN NULL ELSE 1 END, 'ACTIVE')
            ON CONFLICT (project_id) DO UPDATE SET active_schema_version = EXCLUDED.active_schema_version,
              schema_metadata_revision = EXCLUDED.schema_metadata_revision
            """)
        .param("project", project)
        .param("version", version, java.sql.Types.INTEGER)
        .update();
  }

  /** activate로 상태 행을 만든 뒤 호출한다. */
  public void schema(UUID project, int version) {
    db.sql("INSERT INTO project_schema(project_id, schema_version, status) VALUES (?, ?, 'ACTIVE')")
        .param(project)
        .param(version)
        .update();
  }

  public UUID field(UUID project, int version, int order, String name, String type) {
    var id = UUID.randomUUID();
    db.sql(
            """
            INSERT INTO schema_field(project_id, schema_version, field_id, api_name, display_name,
              display_order, field_type, nullable) VALUES (?, ?, ?, ?, ?, ?, ?, true)
            """)
        .params(project, version, id, name, name, order, type)
        .update();
    return id;
  }

  public long record(
      UUID project, int version, UUID source, UUID prepareJob, String values, String url) {
    return db.sql(
            """
            INSERT INTO record(project_id, project_source_id, schema_version, prepare_job_id,
              field_values, source_url, collected_at)
            VALUES (:project, :source, :version, :job, :values::jsonb, :url, :collected)
            RETURNING record_id
            """)
        .param("project", project)
        .param("source", source)
        .param("version", version)
        .param("job", prepareJob, java.sql.Types.OTHER)
        .param("values", values)
        .param("url", url, java.sql.Types.VARCHAR)
        .param("collected", COLLECTED.atOffset(ZoneOffset.UTC))
        .query(Long.class)
        .single();
  }

  public void bumpRevision(UUID project) {
    db.sql(
            "UPDATE project_data_state SET dataset_revision = dataset_revision + 1 WHERE project_id = ?")
        .param(project)
        .update();
  }

  /** Ingestion의 REPLACE처럼 이전 버전의 레코드와 스키마를 지우고 새 버전만 남긴다. */
  public void removeOtherVersions(UUID project, int version) {
    for (var table : new String[] {"record", "schema_field", "project_schema"})
      db.sql("DELETE FROM " + table + " WHERE project_id = ? AND schema_version <> ?")
          .param(project)
          .param(version)
          .update();
  }
}
