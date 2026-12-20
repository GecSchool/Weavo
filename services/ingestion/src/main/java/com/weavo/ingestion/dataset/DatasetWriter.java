package com.weavo.ingestion.dataset;

import com.weavo.ingestion.job.ReceiptService.Project;
import com.weavo.ingestion.job.Rejected;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 공개 데이터와 출처별 가드를 바꾼다. 프로젝트 행 잠금 안에서 검사를 모두 마친 뒤에만 쓴다. */
@Repository
class DatasetWriter {
  /** 삭제 후 남을 출처와 삭제할 출처. expected는 공개 전이면 null이다. */
  record Sources(
      UUID change, Integer expected, int target, Set<UUID> remaining, Set<UUID> deletions) {}

  /** unique는 준비 결과와 커넥터 목록에 같은 출처가 두 번 나오지 않았다는 뜻이다. */
  record Replacement(
      Sources sources, Map<UUID, UUID> prepared, Map<UUID, Integer> revisions, boolean unique) {}

  /** change가 null이면 공개 중인 출처, 아니면 그 변경에서 준비 중인 출처가 대상이다. */
  record Connector(UUID change, UUID source, int schemaVersion, int expected, int revision) {}

  record Display(UUID field, String name, String description, int order) {}

  private record Guard(
      String type,
      String status,
      Integer expected,
      int target,
      Set<UUID> targets,
      Set<UUID> additions,
      Set<UUID> deletions,
      JsonNode pending) {}

  private record Active(Integer schemaVersion, Integer revision, boolean deleted) {}

  private record Prepared(UUID source, Integer revision) {}

  private final JdbcClient db;

  DatasetWriter(JdbcClient db) {
    this.db = db;
  }

  /** 승인된 삭제만 적용한다. 같은 변경의 추가 출처가 모두 공개된 뒤여야 한다. */
  int removeSources(Project project, Sources request) {
    var guard = requireChange(project, request, "SOURCE_CHANGE", "UPDATE_SOURCES");
    if (request.deletions().isEmpty() || !request.deletions().equals(guard.deletions())) {
      throw new Rejected("REVISION_CONFLICT", "승인된 삭제 대상과 다릅니다.");
    }
    var added =
        db.sql(
                """
                SELECT project_source_id FROM ingestion_receipt WHERE project_id=? AND change_job_id=?
                  AND operation_or_mode='APPROVED_SOURCE_APPEND' AND status='SUCCEEDED'
                """)
            .params(project.id(), request.change())
            .query(UUID.class)
            .set();
    if (!added.containsAll(guard.additions())) {
      throw new Rejected("SOURCE_NOT_READY", "추가할 출처의 적재가 아직 모두 성공하지 않았습니다.");
    }
    requireRemaining(project, request);
    int deleted = delete(project.id(), request.deletions());
    if (project.activeVersion() != null) bumpRevision(project.id());
    return deleted;
  }

  /** 모든 최종 출처의 준비 결과를 한 번에 공개하고 이전 버전을 정리한다. */
  void replace(Project project, Replacement request) {
    var sources = request.sources();
    var guard = requireChange(project, sources, "SCHEMA_REVISION", "REPLACE");
    if (!request.unique()
        || !sources.remaining().equals(guard.targets())
        || !request.prepared().keySet().equals(guard.targets())
        || !request.revisions().keySet().equals(guard.targets())) {
      throw new Rejected("REVISION_CONFLICT", "승인된 최종 출처와 준비 결과가 다릅니다.");
    }
    requireRemaining(project, sources);
    boolean defined =
        db.sql(
                "SELECT EXISTS(SELECT 1 FROM project_schema WHERE project_id=? AND schema_version=? AND change_job_id=?)")
            .params(project.id(), sources.target(), sources.change())
            .query(Boolean.class)
            .single();
    if (!defined) throw new Rejected("REVISION_CONFLICT", "이 변경에서 준비한 스키마가 없습니다.");
    requirePrepared(project.id(), request, guard.pending());

    var jobs = array(request.prepared().values());
    db.sql(
            "DELETE FROM record WHERE project_id=? AND (schema_version<>? OR prepare_job_id IS NULL OR prepare_job_id<>ALL(?::uuid[]))")
        .params(project.id(), sources.target(), jobs)
        .update();
    db.sql("UPDATE record SET prepare_job_id=NULL WHERE project_id=? AND schema_version=?")
        .params(project.id(), sources.target())
        .update();
    db.sql("UPDATE project_schema SET status='PUBLISHED' WHERE project_id=? AND schema_version=?")
        .params(project.id(), sources.target())
        .update();
    db.sql(
            """
            UPDATE project_data_state SET active_schema_version=?,schema_metadata_revision=schema_metadata_revision+1,
                dataset_revision=dataset_revision+1 WHERE project_id=?
            """)
        .params(sources.target(), project.id())
        .update();
    for (String table : List.of("schema_field", "project_schema")) {
      db.sql("DELETE FROM " + table + " WHERE project_id=? AND schema_version<>?")
          .params(project.id(), sources.target())
          .update();
    }
    request
        .revisions()
        .forEach((source, revision) ->
            db.sql(
                    """
                    INSERT INTO source_write_guard(project_id,project_source_id,active_schema_version,active_connector_revision)
                    VALUES (?,?,?,?) ON CONFLICT (project_id,project_source_id) DO UPDATE
                    SET active_schema_version=EXCLUDED.active_schema_version,
                        active_connector_revision=EXCLUDED.active_connector_revision
                    """)
                .params(project.id(), source, sources.target(), revision)
                .update());
    block(project.id(), sources.deletions());
  }

  private void requirePrepared(UUID project, Replacement request, JsonNode pending) {
    var results = new HashMap<UUID, Prepared>();
    db.sql(
            """
            SELECT job_id,project_source_id,connector_revision FROM ingestion_receipt
            WHERE project_id=? AND change_job_id=? AND schema_version=? AND operation_or_mode='PREPARE'
              AND status='SUCCEEDED' AND normal_extracted_record_count>0 AND job_id=ANY(?::uuid[])
            """)
        .params(
            project,
            request.sources().change(),
            request.sources().target(),
            array(request.prepared().values()))
        .query(row -> {
          results.put(
              row.getObject("job_id", UUID.class),
              new Prepared(
                  row.getObject("project_source_id", UUID.class),
                  row.getObject("connector_revision", Integer.class)));
        });
    request
        .prepared()
        .forEach((source, job) -> {
          var result = results.get(job);
          if (result == null || !source.equals(result.source())) {
            throw new Rejected("REVISION_CONFLICT", "이 변경에서 성공한 준비 결과가 아닙니다.");
          }
          var revision = request.revisions().get(source);
          if (!revision.equals(result.revision()) || !revision.equals(pending(pending, source))) {
            throw new Rejected("STALE_CONNECTOR_REVISION", "준비 결과가 현재 커넥터 버전과 다릅니다.");
          }
        });
  }

  /** result의 connector_revision에는 확인한 현재 버전이나 적용한 버전을 남긴다. */
  void setConnector(Project project, Connector request, ObjectNode result) {
    requireWritable(project);
    if (request.change() != null) {
      setPending(project, request, result);
      return;
    }
    var active = active(project.id(), request.source());
    if (active != null && active.deleted()) {
      throw new Rejected("SOURCE_DELETED", "이미 삭제된 출처입니다.");
    }
    if (active != null) result.put("connector_revision", active.revision());
    if (active == null
        || !Objects.equals(project.activeVersion(), request.schemaVersion())
        || !Objects.equals(active.schemaVersion(), request.schemaVersion())
        || !Objects.equals(active.revision(), request.expected())) {
      throw new Rejected("REVISION_CONFLICT", "공개 중인 스키마 또는 커넥터 버전이 요청과 다릅니다.");
    }
    db.sql(
            "UPDATE source_write_guard SET active_connector_revision=? WHERE project_id=? AND project_source_id=?")
        .params(request.revision(), project.id(), request.source())
        .update();
    result.put("connector_revision", request.revision());
  }

  private void setPending(Project project, Connector request, ObjectNode result) {
    var guard = requireOpen(project, request.change());
    var active = active(project.id(), request.source());
    if (active != null && active.deleted()) {
      throw new Rejected("SOURCE_DELETED", "이미 삭제된 출처입니다.");
    }
    var current = pending(guard.pending(), request.source());
    if (current != null) result.put("connector_revision", current);
    if (guard.target() != request.schemaVersion() || current == null) {
      throw new Rejected("REVISION_CONFLICT", "승인된 변경의 대상 또는 버전과 다릅니다.");
    }
    if (active != null && Objects.equals(active.schemaVersion(), request.schemaVersion())) {
      result.put("connector_revision", active.revision());
      throw alreadyPublished(project.id(), request, active.revision());
    }
    if (current != request.expected()) {
      throw new Rejected("REVISION_CONFLICT", "준비 중인 커넥터 버전이 요청과 다릅니다.");
    }
    for (var item : guard.pending()) {
      if (request.source().toString().equals(item.get("project_source_id").stringValue())) {
        ((ObjectNode) item).put("connector_revision", request.revision());
      }
    }
    db.sql(
            "UPDATE change_guard SET pending_connector_revisions=CAST(? AS jsonb) WHERE project_id=? AND change_job_id=?")
        .params(guard.pending().toString(), project.id(), request.change())
        .update();
    result.put("connector_revision", request.revision());
  }

  // Control은 이 적재 작업을 다시 보내 결과를 확인한 뒤 공개 중인 출처로 동기화한다.
  private Rejected alreadyPublished(UUID project, Connector request, Integer revision) {
    var details = new HashMap<String, Object>();
    details.put("project_source_id", request.source().toString());
    details.put("schema_version", request.schemaVersion());
    details.put("connector_revision", revision);
    db.sql(
            """
            SELECT job_id FROM ingestion_receipt WHERE project_id=? AND project_source_id=? AND status='SUCCEEDED'
              AND operation_or_mode IN ('APPEND','APPROVED_SOURCE_APPEND') AND change_job_id IS NOT NULL
            ORDER BY change_job_id=? DESC,job_id LIMIT 1
            """)
        .params(project, request.source(), request.change())
        .query(UUID.class)
        .optional()
        .ifPresent(job -> details.put("ingestion_job_id", job.toString()));
    return new Rejected("SOURCE_ALREADY_PUBLISHED", "이미 공개된 출처입니다.", details);
  }

  /** 구조는 그대로 두고 이름, 설명, 순서만 바꾼다. */
  void updateMetadata(Project project, int version, long expected, List<Display> fields) {
    requireWritable(project);
    boolean open =
        db.sql("SELECT EXISTS(SELECT 1 FROM change_guard WHERE project_id=? AND status='OPEN')")
            .param(project.id())
            .query(Boolean.class)
            .single();
    if (open) throw new Rejected("CHANGE_PENDING", "진행 중인 변경이 있습니다.");
    if (!Objects.equals(project.activeVersion(), version)
        || !Objects.equals(metadataRevision(project.id()), expected)) {
      throw new Rejected("REVISION_CONFLICT", "공개 스키마 또는 표시 정보 버전이 요청과 다릅니다.");
    }
    var stored =
        db.sql("SELECT field_id FROM schema_field WHERE project_id=? AND schema_version=?")
            .params(project.id(), version)
            .query(UUID.class)
            .set();
    var ids = new HashSet<UUID>();
    var orders = new HashSet<Integer>();
    for (var field : fields) {
      if (!ids.add(field.field()) | !orders.add(field.order()) | field.name().isBlank()) {
        throw new Rejected("INVALID_SCHEMA", "필드 ID와 표시 순서는 중복될 수 없고 표시 이름이 필요합니다.");
      }
    }
    if (!ids.equals(stored)) {
      throw new Rejected("INVALID_SCHEMA", "공개 스키마의 필드 전체와 일치하지 않습니다.");
    }
    for (var field : fields) {
      db.sql(
              "UPDATE schema_field SET display_name=?,description=?,display_order=? WHERE project_id=? AND schema_version=? AND field_id=?")
          .params(
              field.name(),
              field.description(),
              field.order(),
              project.id(),
              version,
              field.field())
          .update();
    }
    db.sql(
            "UPDATE project_data_state SET schema_metadata_revision=schema_metadata_revision+1 WHERE project_id=?")
        .param(project.id())
        .update();
  }

  Long metadataRevision(UUID project) {
    return db
        .sql("SELECT schema_metadata_revision FROM project_data_state WHERE project_id=?")
        .param(project)
        .query((row, n) -> row.getObject("schema_metadata_revision", Long.class))
        .list()
        .stream()
        .filter(Objects::nonNull)
        .findFirst()
        .orElse(null);
  }

  /** 지금 공개 버전에 데이터를 쓸 수 있는 출처. */
  List<UUID> activeSources(UUID project) {
    return db.sql(
            """
            SELECT g.project_source_id FROM source_write_guard g JOIN project_data_state p USING (project_id)
            WHERE g.project_id=? AND g.deleted_at IS NULL AND g.active_schema_version=p.active_schema_version
            ORDER BY g.project_source_id
            """)
        .param(project)
        .query(UUID.class)
        .list();
  }

  private Guard requireChange(Project project, Sources request, String type, String operation) {
    requireWritable(project);
    var guard = requireOpen(project, request.change());
    if (!type.equals(guard.type())
        || !Objects.equals(guard.expected(), request.expected())
        || guard.target() != request.target()
        || !Objects.equals(project.activeVersion(), request.expected())) {
      // 이미 적용한 뒤의 새 작업은 버전 충돌보다 원래 작업을 알려준다.
      rejectApplied(project.id(), request.change(), operation);
      throw new Rejected("REVISION_CONFLICT", "승인된 변경의 종류 또는 버전과 다릅니다.");
    }
    rejectApplied(project.id(), request.change(), operation);
    return guard;
  }

  private void rejectApplied(UUID project, UUID change, String operation) {
    db.sql(
            "SELECT job_id FROM ingestion_receipt WHERE project_id=? AND change_job_id=? AND operation_or_mode=? AND status='SUCCEEDED' LIMIT 1")
        .params(project, change, operation)
        .query(UUID.class)
        .optional()
        .ifPresent(job -> {
          throw new Rejected(
              "ALREADY_APPLIED", "이미 적용된 변경입니다.", Map.of("applied_job_id", job.toString()));
        });
  }

  // 공개 중인 출처가 말없이 빠지거나 이미 지운 출처가 남는 요청은 적용하지 않는다.
  private void requireRemaining(Project project, Sources request) {
    var expected = new HashSet<>(activeSources(project.id()));
    expected.removeAll(request.deletions());
    if (!request.remaining().containsAll(expected)
        || request.deletions().stream().anyMatch(request.remaining()::contains)) {
      throw new Rejected("REVISION_CONFLICT", "남을 출처 목록이 현재 공개 상태와 다릅니다.");
    }
    var all = new HashSet<>(request.remaining());
    all.addAll(request.deletions());
    boolean deleted =
        db.sql(
                "SELECT EXISTS(SELECT 1 FROM source_write_guard WHERE project_id=? AND deleted_at IS NOT NULL AND project_source_id=ANY(?::uuid[]))")
            .params(project.id(), array(all))
            .query(Boolean.class)
            .single();
    if (deleted) throw new Rejected("SOURCE_DELETED", "이미 삭제된 출처가 포함되어 있습니다.");
  }

  private int delete(UUID project, Set<UUID> sources) {
    int deleted =
        db.sql("DELETE FROM record WHERE project_id=? AND project_source_id=ANY(?::uuid[])")
            .params(project, array(sources))
            .update();
    block(project, sources);
    return deleted;
  }

  // 차단 기록을 남겨야 늦게 도착한 적재가 데이터를 되살리지 못한다.
  private void block(UUID project, Set<UUID> sources) {
    for (var source : sources) {
      db.sql(
              """
              INSERT INTO source_write_guard(project_id,project_source_id,deleted_at) VALUES (?,?,now())
              ON CONFLICT (project_id,project_source_id) DO UPDATE
              SET active_schema_version=NULL,active_connector_revision=NULL,deleted_at=now()
              """)
          .params(project, source)
          .update();
    }
  }

  private void bumpRevision(UUID project) {
    db.sql("UPDATE project_data_state SET dataset_revision=dataset_revision+1 WHERE project_id=?")
        .param(project)
        .update();
  }

  static void requireWritable(Project project) {
    if (project == null) throw new Rejected("REVISION_CONFLICT", "준비된 프로젝트를 찾을 수 없습니다.");
    if (!project.writable()) throw new Rejected("PROJECT_DELETED", "삭제 중인 프로젝트입니다.");
  }

  private Guard requireOpen(Project project, UUID change) {
    var guard =
        db.sql(
                """
                SELECT change_type,status,expected_schema_version,target_schema_version,target_project_source_ids::text AS targets,
                    add_project_source_ids::text AS additions,delete_project_source_ids::text AS deletions,
                    pending_connector_revisions::text AS pending
                FROM change_guard WHERE project_id=? AND change_job_id=?
                """)
            .params(project.id(), change)
            .query((row, n) ->
                new Guard(
                    row.getString("change_type"),
                    row.getString("status"),
                    row.getObject("expected_schema_version", Integer.class),
                    row.getInt("target_schema_version"),
                    ids(row.getString("targets")),
                    ids(row.getString("additions")),
                    ids(row.getString("deletions")),
                    JsonMapper.shared().readTree(row.getString("pending"))))
            .optional()
            .orElseThrow(() -> new Rejected("REVISION_CONFLICT", "시작된 변경을 찾을 수 없습니다."));
    if (!"OPEN".equals(guard.status())) {
      throw new Rejected("CHANGE_CLOSED", "이미 종료된 변경입니다.");
    }
    return guard;
  }

  private Active active(UUID project, UUID source) {
    return db.sql(
            "SELECT active_schema_version,active_connector_revision,deleted_at FROM source_write_guard WHERE project_id=? AND project_source_id=?")
        .params(project, source)
        .query((row, n) ->
            new Active(
                row.getObject("active_schema_version", Integer.class),
                row.getObject("active_connector_revision", Integer.class),
                row.getObject("deleted_at") != null))
        .optional()
        .orElse(null);
  }

  private static Integer pending(JsonNode revisions, UUID source) {
    for (var item : revisions) {
      if (source.toString().equals(item.get("project_source_id").stringValue())) {
        return item.get("connector_revision").intValue();
      }
    }
    return null;
  }

  private static Set<UUID> ids(String json) {
    var ids = new LinkedHashSet<UUID>();
    for (var id : JsonMapper.shared().readTree(json)) ids.add(UUID.fromString(id.stringValue()));
    return ids;
  }

  private static String[] array(Collection<UUID> ids) {
    return ids.stream().map(UUID::toString).toArray(String[]::new);
  }
}
