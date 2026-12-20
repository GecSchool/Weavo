package com.weavo.ingestion.query;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class SchemaQuery {
  public record Field(
      UUID fieldId,
      String apiName,
      String displayName,
      String description,
      int displayOrder,
      String type,
      boolean nullable) {}

  public record Schema(List<Field> fields) {}

  public record Active(
      UUID projectId,
      boolean isPublic,
      Integer schemaVersion,
      Long schemaMetadataRevision,
      Schema schema) {}

  public record Prepared(UUID projectId, int schemaVersion, List<Field> fields) {}

  private record Row(UUID project, Integer version, Long revision, Field field) {}

  private final JdbcClient db;

  public SchemaQuery(JdbcClient db) {
    this.db = db;
  }

  /** 없거나 삭제 중이거나 공개 전인 프로젝트는 비공개로 반환한다. */
  public List<Active> active(List<UUID> projects) {
    var rows =
        db.sql(
                """
                SELECT t.project_id, p.active_schema_version, p.schema_metadata_revision, f.*
                FROM unnest(?::uuid[]) WITH ORDINALITY AS t(project_id, position)
                LEFT JOIN project_data_state p ON p.project_id = t.project_id AND p.write_state = 'ACTIVE'
                LEFT JOIN LATERAL (
                    SELECT field_id, api_name, display_name, description, display_order, field_type, nullable
                    FROM schema_field
                    WHERE project_id = p.project_id AND schema_version = p.active_schema_version
                ) f ON true
                ORDER BY t.position, f.display_order
                """)
            .param(projects.stream().distinct().map(UUID::toString).toArray(String[]::new))
            .query((row, n) ->
                new Row(
                    row.getObject("project_id", UUID.class),
                    row.getObject("active_schema_version", Integer.class),
                    row.getObject("schema_metadata_revision", Long.class),
                    row.getObject("field_id") == null ? null : field(row)))
            .list();
    var results = new ArrayList<Active>();
    for (var row : rows) {
      if (row.version() == null) {
        results.add(new Active(row.project(), false, null, null, null));
        continue;
      }
      // 공개 버전의 정의가 없으면 저장 상태가 잘못된 것이므로 빈 스키마로 넘기지 않는다.
      if (row.field() == null) {
        throw new DataRetrievalFailureException("Published schema has no fields");
      }
      if (results.isEmpty() || !results.getLast().projectId().equals(row.project())) {
        results.add(
            new Active(
                row.project(), true, row.version(), row.revision(), new Schema(new ArrayList<>())));
      }
      results.getLast().schema().fields().add(row.field());
    }
    return results;
  }

  /** 최초 공개 전의 승인 정의만 반환한다. 공개 후 준비 중인 다음 버전은 노출하지 않는다. */
  public Optional<Prepared> prepared(UUID project, int version) {
    var fields =
        db.sql(
                """
                SELECT f.* FROM project_data_state p
                JOIN project_schema s ON s.project_id = p.project_id AND s.status = 'PREPARED'
                JOIN schema_field f ON f.project_id = s.project_id AND f.schema_version = s.schema_version
                WHERE p.project_id = ? AND s.schema_version = ?
                  AND p.write_state = 'ACTIVE' AND p.active_schema_version IS NULL
                ORDER BY f.display_order
                """)
            .params(project, version)
            .query((row, n) -> field(row))
            .list();
    return fields.isEmpty()
        ? Optional.empty()
        : Optional.of(new Prepared(project, version, fields));
  }

  private static Field field(ResultSet row) throws SQLException {
    return new Field(
        row.getObject("field_id", UUID.class),
        row.getString("api_name"),
        row.getString("display_name"),
        row.getString("description"),
        row.getInt("display_order"),
        row.getString("field_type"),
        row.getBoolean("nullable"));
  }
}
