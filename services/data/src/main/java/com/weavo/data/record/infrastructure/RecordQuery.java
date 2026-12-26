package com.weavo.data.record.infrastructure;

import com.weavo.data.record.domain.RecordField;
import com.weavo.data.record.domain.RecordFilter;
import com.weavo.data.record.domain.RecordSort;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 스키마 교체 중에도 공개 버전·필드 정의·레코드를 같은 시점으로 읽는다. */
@Repository
public class RecordQuery {
  /** values는 api_name별 JSON 원문이다. 레코드가 없거나 값이 없는 필드는 null이다. */
  public record Snapshot(int activeVersion, Map<String, String> values, Optional<Found> record) {}

  public record Found(long id, UUID projectSourceId, String sourceUrl, Instant collectedAt) {}

  /** 필드는 표시 순서를 따른다. */
  public record Published(int version, long datasetRevision, List<RecordField> fields) {}

  public record Row(Found record, Map<String, String> values) {}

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
          Optional<Found> found =
              rows.getObject("project_source_id") == null
                  ? Optional.empty()
                  : Optional.of(found(rows));
          var values = new LinkedHashMap<String, String>();
          do {
            var name = rows.getString("api_name");
            if (name != null) values.put(name, rows.getString("value"));
          } while (rows.next());
          return Optional.of(new Snapshot(version, values, found));
        });
  }

  /** 공개 데이터가 없는 프로젝트는 비어 있다. */
  public Optional<Published> published(UUID projectId) {
    return db.sql(
            """
            SELECT p.active_schema_version, p.dataset_revision, f.field_id, f.api_name, f.field_type
            FROM project_data_state p
            LEFT JOIN schema_field f
              ON f.project_id = p.project_id AND f.schema_version = p.active_schema_version
            WHERE p.project_id = ? AND p.write_state = 'ACTIVE'
              AND p.active_schema_version IS NOT NULL
            ORDER BY f.display_order
            """)
        .param(projectId)
        .query(rows -> {
          if (!rows.next()) return Optional.empty();
          int version = rows.getInt("active_schema_version");
          long revision = rows.getLong("dataset_revision");
          var fields = new ArrayList<RecordField>();
          do {
            var id = rows.getObject("field_id", UUID.class);
            if (id != null)
              fields.add(
                  new RecordField(rows.getString("api_name"), rows.getString("field_type"), id));
          } while (rows.next());
          return Optional.of(new Published(version, revision, fields));
        });
  }

  public boolean isPublic(UUID projectId, int version, long recordId) {
    return db.sql(
            """
            SELECT EXISTS (SELECT 1 FROM record WHERE project_id = ? AND record_id = ?
              AND schema_version = ? AND prepare_job_id IS NULL)
            """)
        .params(projectId, recordId, version)
        .query(Boolean.class)
        .single();
  }

  /** 공개 레코드가 있는 출처. 레코드 수와 무관하게 끝나도록 record_latest 인덱스에서 출처마다 한 번만 읽는다. */
  public Set<UUID> publicSources(UUID projectId, int version) {
    return db.sql(
            """
            WITH RECURSIVE source AS (
              (SELECT project_source_id AS id FROM record
               WHERE project_id = :project AND schema_version = :version AND prepare_job_id IS NULL
               ORDER BY project_source_id LIMIT 1)
              UNION ALL
              SELECT (SELECT project_source_id FROM record
                      WHERE project_id = :project AND schema_version = :version
                        AND prepare_job_id IS NULL AND project_source_id > source.id
                      ORDER BY project_source_id LIMIT 1)
              FROM source WHERE source.id IS NOT NULL
            )
            SELECT id FROM source WHERE id IS NOT NULL
            """)
        .param("project", projectId)
        .param("version", version)
        .query(UUID.class)
        .set();
  }

  /**
   * published와 같은 REPEATABLE READ 트랜잭션에서 호출해야 시점이 맞는다. after가 있으면 정렬 순서에서 그 레코드 다음부터 읽는다. sources는
   * project_source_id별 source_id이며 source_id 조건이 없으면 비어 있다.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public List<Row> list(
      UUID projectId,
      int version,
      List<RecordField> selected,
      List<RecordFilter> filters,
      RecordSort sort,
      Map<UUID, UUID> sources,
      Long after,
      int limit) {
    var conditions = new StringBuilder();
    var params = new LinkedHashMap<String, Object>();
    for (var filter : filters) {
      var name = "value" + params.size();
      conditions.append(" AND ").append(condition(filter, name));
      if (!filter.operator().equals("is_null")) params.put(name, filter.value());
    }
    var from = "FROM record r";
    if (!sources.isEmpty()) {
      from +=
          " JOIN unnest(:projectSources::uuid[], :sourceIds::uuid[]) m(project_source_id, source_id)"
              + " ON m.project_source_id = r.project_source_id";
      params.put("projectSources", uuids(sources.keySet()));
      params.put("sourceIds", uuids(sources.values()));
    }
    var direction = sort.ascending() ? " ASC" : " DESC";
    // record_id는 유일하고 null이 없어 기본 키 순서만으로 정렬한다.
    boolean byId = sort.field().name().equals("record_id");
    var key = value(sort.field());
    var order = byId ? "" : key + direction + " NULLS LAST, ";
    var last = "";
    if (after != null) {
      params.put("after", after);
      var beyond = sort.ascending() ? " > " : " < ";
      var laterId = "r.record_id" + beyond + ":after";
      if (byId) {
        conditions.append(" AND ").append(laterId);
      } else {
        // 정렬값을 DB 안에서만 비교해 큰 수와 나노초의 정밀도를 유지한다.
        last =
            "WITH last AS MATERIALIZED (SELECT "
                + key
                + " AS key "
                + from
                + " WHERE r.project_id = :project AND r.record_id = :after) ";
        var lastKey = "(SELECT key FROM last)";
        conditions.append(
            " AND CASE WHEN %2$s IS NULL THEN %1$s IS NULL AND %4$s ELSE %1$s IS NULL OR %1$s%3$s%2$s OR (%1$s = %2$s AND %4$s) END"
                .formatted(key, lastKey, beyond, laterId));
      }
    }
    var sql =
        last
            + """
            SELECT r.record_id, r.project_source_id, r.source_url, r.collected_at,
                   ARRAY(SELECT (r.field_values -> s.field_id)::text
                         FROM unnest(:selected::text[]) WITH ORDINALITY s(field_id, position)
                         ORDER BY s.position) AS field_json
            """
            + from
            + """

            WHERE r.project_id = :project AND r.schema_version = :version AND r.prepare_job_id IS NULL
            """
            + conditions
            + (" ORDER BY " + order + "r.record_id" + direction + " LIMIT :limit");
    return db.sql(sql)
        .params(params)
        .param("selected", selected.stream().map(f -> f.id().toString()).toArray(String[]::new))
        .param("project", projectId)
        .param("version", version)
        .param("limit", limit)
        .query((rows, n) -> {
          var json = (String[]) rows.getArray("field_json").getArray();
          var values = new LinkedHashMap<String, String>();
          for (int i = 0; i < json.length; i++) values.put(selected.get(i).name(), json[i]);
          return new Row(found(rows), values);
        })
        .list();
  }

  private static String condition(RecordFilter filter, String name) {
    var value = value(filter.field());
    var operand = ":" + name;
    if (!filter.field().system() && filter.field().type().equals("datetime"))
      operand = "rtrim(" + operand + ", 'Z')";
    return switch (filter.operator()) {
      case "is_null" -> value + (Boolean.TRUE.equals(filter.value()) ? " IS NULL" : " IS NOT NULL");
      // LIKE와 달리 %와 _도 일반 문자로 비교한다.
      case "contains" -> "strpos(lower(" + text(filter.field()) + "), lower(" + operand + ")) > 0";
      case "eq" -> value + " = " + operand;
      case "gt" -> value + " > " + operand;
      case "gte" -> value + " >= " + operand;
      case "lt" -> value + " < " + operand;
      case "lte" -> value + " <= " + operand;
      default -> throw new IllegalArgumentException("Unknown operator");
    };
  }

  /** 정렬과 비교에 쓰는 SQL 식. 문자열은 DB 설정과 무관하게 코드 순서로 비교한다. */
  private static String value(RecordField field) {
    if (field.system()) {
      return switch (field.name()) {
        case "record_id" -> "r.record_id";
        case "collected_at" -> "r.collected_at";
        case "source_id" -> "m.source_id";
        case "source_url" -> "r.source_url COLLATE \"C\"";
        default -> throw new IllegalArgumentException("Unknown system field");
      };
    }
    return switch (field.type()) {
      case "number" -> text(field) + "::numeric";
      // 저장 형식이 고정된 UTC 문자열이라 Z만 빼면 나노초까지 문자열 순서가 시간 순서와 같다.
      case "datetime" -> "rtrim(" + text(field) + ", 'Z') COLLATE \"C\"";
      default -> text(field) + " COLLATE \"C\"";
    };
  }

  /** 필드 ID는 DB에서 읽은 UUID라 SQL에 넣어도 안전하다. 요청 값은 항상 바인딩한다. */
  private static String text(RecordField field) {
    return "(r.field_values ->> '" + field.id() + "')";
  }

  private static String[] uuids(Collection<UUID> ids) {
    return ids.stream().map(UUID::toString).toArray(String[]::new);
  }

  private static Found found(ResultSet row) throws SQLException {
    return new Found(
        row.getLong("record_id"),
        row.getObject("project_source_id", UUID.class),
        row.getString("source_url"),
        row.getObject("collected_at", OffsetDateTime.class).toInstant());
  }
}
