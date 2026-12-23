package com.weavo.ingestion.collection.infrastructure;

import com.weavo.ingestion.collection.domain.IngestRequest;
import com.weavo.ingestion.collection.domain.IngestRequest.Field;
import com.weavo.ingestion.collection.domain.WriteMode;
import com.weavo.ingestion.collection.domain.WriteMode.ChangeType;
import com.weavo.ingestion.job.ReceiptService.Project;
import com.weavo.ingestion.job.Rejected;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 프로젝트 행 잠금 아래에서 가드를 확인하고 레코드와 공개 상태를 바꾼다. */
@Repository
public class RecordWriter {
  public record Row(ObjectNode values, String sourceUrl, String collectedAt) {}

  public record Written(int inserted, Long datasetRevision) {}

  private record SourceGuard(Integer version, Integer revision, boolean deleted) {}

  private record Change(String type, String status, int target, String sources, String pending) {}

  private record Stored(UUID id, String apiName, String type, boolean nullable) {}

  private final JdbcClient db;

  public RecordWriter(JdbcClient db) {
    this.db = db;
  }

  /** 추출 전에 한 번, 잠금을 잡은 뒤 다시 한 번 호출한다. 쓰기를 막을 이유가 있으면 던진다. */
  public void authorize(Project project, IngestRequest request) {
    if (project == null) throw new Rejected("REVISION_CONFLICT", "준비된 프로젝트를 찾을 수 없습니다.");
    if (!project.writable()) throw new Rejected("PROJECT_DELETED", "삭제 중인 프로젝트입니다.");
    var source = source(request);
    if (source != null && source.deleted()) {
      throw new Rejected("SOURCE_DELETED", "이미 삭제된 출처입니다.");
    }
    Integer pending = null;
    if (request.recurring()) {
      requireActive(project, request);
    } else {
      pending = requireChange(project, request);
    }
    // 이미 공개된 출처는 활성 revision을 따른다. 리비전 준비는 공개 전까지 변경별 revision을 쓴다.
    boolean active =
        request.mode() != WriteMode.PREPARE
            && source != null
            && Integer.valueOf(request.schemaVersion()).equals(source.version());
    Integer expected = active ? source.revision() : pending;
    if (expected == null || expected != request.connectorRevision()) {
      throw new Rejected("STALE_CONNECTOR_REVISION", "현재 유효한 커넥터 버전과 다릅니다.");
    }
    requireDefinition(request);
  }

  private static void requireActive(Project project, IngestRequest request) {
    if (project.activeVersion() == null || project.activeVersion() != request.schemaVersion()) {
      throw new Rejected("REVISION_CONFLICT", "공개 스키마 버전이 요청과 다릅니다.");
    }
  }

  private Integer requireChange(Project project, IngestRequest request) {
    var change =
        db.sql(
                """
                SELECT change_type,status,target_schema_version,target_project_source_ids::text AS targets,
                    add_project_source_ids::text AS additions,pending_connector_revisions::text AS pending
                FROM change_guard WHERE project_id=? AND change_job_id=?
                """)
            .params(request.project(), request.change())
            .query((row, n) ->
                new Change(
                    row.getString("change_type"),
                    row.getString("status"),
                    row.getInt("target_schema_version"),
                    row.getString(
                        request.changeType() == ChangeType.SOURCE_CHANGE ? "additions" : "targets"),
                    row.getString("pending")))
            .optional()
            .orElseThrow(() -> new Rejected("REVISION_CONFLICT", "시작된 변경을 찾을 수 없습니다."));
    if (!"OPEN".equals(change.status())) {
      throw new Rejected("CHANGE_CLOSED", "이미 종료된 변경입니다.");
    }
    boolean targeted = false;
    for (var id : JsonMapper.shared().readTree(change.sources())) {
      targeted |= request.projectSource().toString().equals(id.stringValue());
    }
    if (!targeted
        || !request.changeType().name().equals(change.type())
        || change.target() != request.schemaVersion()) {
      throw new Rejected("REVISION_CONFLICT", "승인된 변경의 종류, 대상 또는 버전과 다릅니다.");
    }
    if (request.changeType() == ChangeType.SOURCE_CHANGE) {
      requireActive(project, request);
    } else {
      requirePrepared(request);
    }
    for (var item : JsonMapper.shared().readTree(change.pending())) {
      if (request.projectSource().toString().equals(item.get("project_source_id").stringValue())) {
        return item.get("connector_revision").intValue();
      }
    }
    return null;
  }

  private void requirePrepared(IngestRequest request) {
    boolean prepared =
        db.sql(
                "SELECT EXISTS(SELECT 1 FROM project_schema WHERE project_id=? AND schema_version=? AND change_job_id=?)")
            .params(request.project(), request.schemaVersion(), request.change())
            .query(Boolean.class)
            .single();
    if (!prepared) throw new Rejected("REVISION_CONFLICT", "이 변경에서 준비한 스키마가 없습니다.");
  }

  // 표시 이름과 설명은 추출에 영향을 주지 않으므로 비교하지 않는다.
  private void requireDefinition(IngestRequest request) {
    var stored =
        db.sql(
                "SELECT field_id,api_name,field_type,nullable FROM schema_field WHERE project_id=? AND schema_version=?")
            .params(request.project(), request.schemaVersion())
            .query((row, n) ->
                new Stored(
                    row.getObject("field_id", UUID.class),
                    row.getString("api_name"),
                    row.getString("field_type"),
                    row.getBoolean("nullable")))
            .list();
    var requested = request.fields().stream().map(RecordWriter::definition).toList();
    if (!new HashSet<>(stored).equals(new HashSet<>(requested))) {
      throw new Rejected("REVISION_CONFLICT", "저장된 스키마 정의와 요청이 다릅니다.");
    }
  }

  private static Stored definition(Field field) {
    return new Stored(
        field.id(),
        field.apiName(),
        field.type().name().toLowerCase(Locale.ROOT),
        field.nullable());
  }

  private SourceGuard source(IngestRequest request) {
    return db.sql(
            "SELECT active_schema_version,active_connector_revision,deleted_at FROM source_write_guard WHERE project_id=? AND project_source_id=?")
        .params(request.project(), request.projectSource())
        .query((row, n) ->
            new SourceGuard(
                row.getObject("active_schema_version", Integer.class),
                row.getObject("active_connector_revision", Integer.class),
                row.getObject("deleted_at") != null))
        .optional()
        .orElse(null);
  }

  /** rows는 목록 순서다. 앞쪽 항목의 record_id가 커지도록 뒤에서부터 저장한다. */
  public Written write(Project project, UUID job, IngestRequest request, List<Row> rows) {
    boolean prepare = request.mode() == WriteMode.PREPARE;
    int inserted = insert(request, prepare ? job : null, rows);
    if (prepare) return new Written(inserted, null);

    boolean published = project.activeVersion() == null;
    if (published) {
      db.sql("UPDATE project_schema SET status='PUBLISHED' WHERE project_id=? AND schema_version=?")
          .params(request.project(), request.schemaVersion())
          .update();
      db.sql(
              "UPDATE project_data_state SET active_schema_version=?,schema_metadata_revision=0 WHERE project_id=?")
          .params(request.schemaVersion(), request.project())
          .update();
    }
    if (!request.recurring()) {
      db.sql(
              """
              INSERT INTO source_write_guard(project_id,project_source_id,active_schema_version,active_connector_revision)
              VALUES (?,?,?,?) ON CONFLICT (project_id,project_source_id) DO UPDATE
              SET active_schema_version=EXCLUDED.active_schema_version,
                  active_connector_revision=EXCLUDED.active_connector_revision
              """)
          .params(
              request.project(),
              request.projectSource(),
              request.schemaVersion(),
              request.connectorRevision())
          .update();
    }
    long revision =
        db.sql(
                "UPDATE project_data_state SET dataset_revision=dataset_revision+? WHERE project_id=? RETURNING dataset_revision")
            .params(published || inserted > 0 ? 1 : 0, request.project())
            .query(Long.class)
            .single();
    return new Written(inserted, revision);
  }

  // 한 문장으로 저장해 이번 작업의 행끼리는 비교하지 않는다. 값이 같은 서로 다른 게시물은 보존한다.
  private int insert(IngestRequest request, UUID prepareJob, List<Row> rows) {
    var batch = JsonMapper.shared().createArrayNode();
    for (var row : rows.reversed()) {
      var item = batch.addObject().put("url", row.sourceUrl()).put("at", row.collectedAt());
      item.set("values", row.values());
    }
    return db.sql(
            """
            INSERT INTO record(project_id,project_source_id,schema_version,prepare_job_id,field_values,source_url,collected_at)
            SELECT :project,:source,:version,CAST(:prepare AS uuid),item->'values',item->>'url',CAST(item->>'at' AS timestamptz)
            FROM jsonb_array_elements(CAST(:rows AS jsonb)) WITH ORDINALITY AS batch(item,position)
            WHERE CAST(:prepare AS uuid) IS NOT NULL OR NOT EXISTS (
                SELECT 1 FROM record r WHERE r.project_id=:project AND r.project_source_id=:source
                  AND r.schema_version=:version AND r.prepare_job_id IS NULL AND r.field_values=item->'values')
            ORDER BY batch.position
            """)
        .param("project", request.project())
        .param("source", request.projectSource())
        .param("version", request.schemaVersion())
        .param("prepare", prepareJob == null ? null : prepareJob.toString())
        .param("rows", batch.toString())
        .update();
  }
}
