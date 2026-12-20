package com.weavo.ingestion.query;

import com.weavo.http.ApiError;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Control 전용 조회. 저장소 장애를 빈 결과로 바꾸지 않고 503으로 알린다. */
@RestController
public class InternalQueryController {
  private static final Logger LOG = LoggerFactory.getLogger(InternalQueryController.class);

  public record SourceTarget(@NotNull UUID projectId, @NotNull UUID projectSourceId) {}

  public record LatestRequest(
      @NotNull UUID sourceId, @NotEmpty List<@NotNull @Valid SourceTarget> targets) {}

  public record LatestResponse(UUID sourceId, List<RecordQuery.Latest> projects) {}

  public record SchemasRequest(@NotEmpty List<@NotNull UUID> projectIds) {}

  public record SchemasResponse(List<SchemaQuery.Active> projects) {}

  public record PreviewResponse(UUID projectId, UUID projectSourceId, long recordCount) {}

  private final RecordQuery records;
  private final SchemaQuery schemas;
  private final DeletionPreviewQuery previews;

  public InternalQueryController(
      RecordQuery records, SchemaQuery schemas, DeletionPreviewQuery previews) {
    this.records = records;
    this.schemas = schemas;
    this.previews = previews;
  }

  @PostMapping("/internal/v1/project-sources/latest-records:query")
  public ResponseEntity<?> latest(@Valid @RequestBody LatestRequest request) {
    var targets =
        request.targets().stream()
            .map(t -> new RecordQuery.Target(t.projectId(), t.projectSourceId()))
            .toList();
    try {
      return read(
          "LATEST_RECORDS_QUERY_FAILED",
          "최신 저장 데이터 조회에 실패했습니다.",
          Map.of(
              "source_id",
              request.sourceId(),
              "project_ids",
              targets.stream().map(RecordQuery.Target::projectId).distinct().toList()),
          () -> ResponseEntity.ok(new LatestResponse(request.sourceId(), records.latest(targets))));
    } catch (RecordQuery.NotPublished unpublished) {
      return ResponseEntity.status(409)
          .body(ApiError.of("PROJECT_NOT_PUBLISHED", "공개된 데이터가 없는 프로젝트가 있습니다.", false));
    }
  }

  @PostMapping("/internal/v1/project-schemas:query")
  public ResponseEntity<?> schemas(@Valid @RequestBody SchemasRequest request) {
    return read(
        "SCHEMA_QUERY_FAILED",
        "공개 스키마 조회에 실패했습니다.",
        Map.of("project_ids", request.projectIds()),
        () -> ResponseEntity.ok(new SchemasResponse(schemas.active(request.projectIds()))));
  }

  @GetMapping("/internal/v1/projects/{project}/schemas/{version}/prepared")
  public ResponseEntity<?> prepared(
      @PathVariable("project") UUID project, @PathVariable("version") int version) {
    return read(
        "SCHEMA_QUERY_FAILED",
        "준비된 스키마 조회에 실패했습니다.",
        Map.of("project_id", project),
        () -> {
          var found = schemas.prepared(project, version);
          if (found.isPresent()) return ResponseEntity.ok(found.get());
          return ResponseEntity.status(404).body(ApiError.of("NOT_FOUND", "준비된 스키마가 없습니다.", false));
        });
  }

  @PostMapping("/internal/source-data/deletion-preview")
  public ResponseEntity<?> deletionPreview(@Valid @RequestBody SourceTarget target) {
    return read(
        "DELETION_PREVIEW_FAILED",
        "삭제 대상 건수 조회에 실패했습니다.",
        Map.of("project_source_id", target.projectSourceId()),
        () ->
            ResponseEntity.ok(
                new PreviewResponse(
                    target.projectId(),
                    target.projectSourceId(),
                    previews.find(target.projectId(), target.projectSourceId()))));
  }

  private static ResponseEntity<?> read(
      String code, String message, Map<String, Object> details, Supplier<ResponseEntity<?>> query) {
    try {
      return query.get();
    } catch (DataAccessException failure) {
      LOG.warn("Internal query failed code={} cause={}", code, failure.getClass().getSimpleName());
      return ResponseEntity.status(503)
          .body(new ApiError(new ApiError.Detail(code, message, details, true)));
    }
  }
}
