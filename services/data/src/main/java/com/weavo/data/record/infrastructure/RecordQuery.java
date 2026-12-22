package com.weavo.data.record.infrastructure;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 공개 버전·필드 정의·레코드를 한 문장으로 읽어 스키마 교체 중에도 시점을 맞춘다. */
@Repository
public class RecordQuery {
  /** values는 api_name별 JSON 원문이다. 레코드가 없거나 값이 없는 필드는 null이다. */
  public record Snapshot(int activeVersion, Map<String, String> values, Optional<Found> record) {}

  public record Found(long id, UUID projectSourceId, String sourceUrl, Instant collectedAt) {}

  private final JdbcClient db;

  public RecordQuery(JdbcClient db) {
    this.db = db;
  }

  /** 공개 데이터가 없는 프로젝트는 비어 있다. 레코드가 없어도 공개 버전과 필드는 반환한다. */
  public Optional<Snapshot> find(UUID projectId, long recordId) {
    return db.sql(
            """
            SELECT p.active_schema_version, f.api_name,
                   (r.field_values -> f.field_id::text)::text AS value,
                   r.record_id, r.project_source_id, r.source_url, r.collected_at
            FROM project_data_state p
            LEFT JOIN schema_field f
              ON f.project_id = p.project_id AND f.schema_version = p.active_schema_version
            LEFT JOIN record r
              ON r.project_id = p.project_id AND r.schema_version = p.active_schema_version
                AND r.record_id = ? AND r.prepare_job_id IS NULL
            WHERE p.project_id = ? AND p.write_state = 'ACTIVE'
              AND p.active_schema_version IS NOT NULL
            ORDER BY f.display_order
            """)
        .param(recordId)
        .param(projectId)
        .query(rows -> {
          if (!rows.next()) return Optional.empty();
          int version = rows.getInt("active_schema_version");
          Optional<Found> found = Optional.empty();
          var source = rows.getObject("project_source_id", UUID.class);
          if (source != null) {
            found =
                Optional.of(
                    new Found(
                        rows.getLong("record_id"),
                        source,
                        rows.getString("source_url"),
                        rows.getObject("collected_at", OffsetDateTime.class).toInstant()));
          }
          var values = new LinkedHashMap<String, String>();
          do {
            var name = rows.getString("api_name");
            if (name != null) values.put(name, rows.getString("value"));
          } while (rows.next());
          return Optional.of(new Snapshot(version, values, found));
        });
  }
}
