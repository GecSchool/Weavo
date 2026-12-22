package com.weavo.ingestion.query;

import com.fasterxml.jackson.annotation.JsonRawValue;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 공개 버전의 출처별 최신 레코드를 한 문장으로 읽어 대상 사이의 시점을 맞춘다. */
@Repository
public class RecordQuery {
  public record Target(UUID projectId, UUID projectSourceId) {}

  public record Latest(
      UUID projectId,
      UUID projectSourceId,
      int schemaVersion,
      long datasetRevision,
      List<Values> latestRecords) {}

  // 저장한 JSON을 그대로 내보내 큰 수의 정밀도를 유지한다.
  public record Values(@JsonRawValue String fieldValues) {}

  /** 공개 전 프로젝트에는 비교할 버전이 없다. 0건으로 바꾸지 않는다. */
  public static final class NotPublished extends RuntimeException {}

  private record Row(Target target, Integer version, Long revision, String values) {}

  private final JdbcClient db;

  public RecordQuery(JdbcClient db) {
    this.db = db;
  }

  public List<Latest> latest(List<Target> requested) {
    var targets = requested.stream().distinct().toList();
    var rows =
        db.sql(
                """
                SELECT t.project_id, t.project_source_id, p.active_schema_version, p.dataset_revision,
                       r.field_values::text AS field_values
                FROM unnest(?::uuid[], ?::uuid[]) WITH ORDINALITY AS t(project_id, project_source_id, position)
                LEFT JOIN project_data_state p ON p.project_id = t.project_id AND p.write_state = 'ACTIVE'
                LEFT JOIN LATERAL (
                    SELECT record_id, field_values FROM record
                    WHERE project_id = p.project_id AND schema_version = p.active_schema_version
                      AND project_source_id = t.project_source_id AND prepare_job_id IS NULL
                    ORDER BY record_id DESC LIMIT 3
                ) r ON true
                ORDER BY t.position, r.record_id DESC
                """)
            .param(targets.stream().map(t -> t.projectId().toString()).toArray(String[]::new))
            .param(targets.stream().map(t -> t.projectSourceId().toString()).toArray(String[]::new))
            .query((row, n) ->
                new Row(
                    new Target(
                        row.getObject("project_id", UUID.class),
                        row.getObject("project_source_id", UUID.class)),
                    row.getObject("active_schema_version", Integer.class),
                    row.getObject("dataset_revision", Long.class),
                    row.getString("field_values")))
            .list();
    var results = new ArrayList<Latest>();
    Target previous = null;
    for (var row : rows) {
      if (row.version() == null) throw new NotPublished();
      if (!row.target().equals(previous)) {
        previous = row.target();
        results.add(
            new Latest(
                previous.projectId(),
                previous.projectSourceId(),
                row.version(),
                row.revision(),
                new ArrayList<>()));
      }
      if (row.values() != null) {
        results.getLast().latestRecords().add(new Values(row.values()));
      }
    }
    return results;
  }
}
