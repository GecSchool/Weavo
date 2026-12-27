package com.weavo.data.record.api;

import com.weavo.data.record.application.RecordService;
import com.weavo.data.record.infrastructure.SourceMappingClient.SourcesUnavailable;
import com.weavo.http.ApiError;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{p}/v{v}/records")
public class RecordController {
  private static final Logger LOG = LoggerFactory.getLogger(RecordController.class);

  private final RecordService records;

  public RecordController(RecordService records) {
    this.records = records;
  }

  @GetMapping("/{r}")
  ResponseEntity<?> find(
      @PathVariable("p") UUID projectId,
      @PathVariable("v") int schemaVersion,
      @PathVariable("r") long recordId,
      @RequestParam(name = "fields", required = false) String fields) {
    try {
      // 끝의 빈 이름도 없는 필드로 거절하도록 버리지 않고 나눈다.
      var names = fields == null ? null : List.of(fields.split(",", -1));
      return ResponseEntity.ok(
          new RecordResponse(records.find(projectId, schemaVersion, recordId, names)));
    } catch (RecordService.VersionGone gone) {
      int latest = gone.latestVersion();
      return versionGone(
          latest, "/api/projects/" + projectId + "/v" + latest + "/records/" + recordId);
    }
  }

  record RecordResponse(Map<String, Object> data) {}

  private static ResponseEntity<ApiError> versionGone(int latest, String path) {
    return ResponseEntity.status(HttpStatus.GONE)
        .body(
            new ApiError(
                new ApiError.Detail(
                    "SCHEMA_VERSION_GONE",
                    "종료된 버전입니다. 최신 버전을 사용해 주세요.",
                    Map.of("latest_version", latest, "latest_path", path),
                    false)));
  }

  @ExceptionHandler(RecordService.VersionNotFound.class)
  ResponseEntity<ApiError> versionNotFound() {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(ApiError.of("SCHEMA_VERSION_NOT_FOUND", "공개된 데이터 버전이 없습니다.", false));
  }

  @ExceptionHandler(RecordService.RecordNotFound.class)
  ResponseEntity<ApiError> recordNotFound() {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(ApiError.of("RECORD_NOT_FOUND", "레코드를 찾을 수 없습니다.", false));
  }

  @ExceptionHandler(RecordService.UnknownField.class)
  ResponseEntity<ApiError> unknownField() {
    return ResponseEntity.badRequest()
        .body(ApiError.of("INVALID_REQUEST", "fields의 필드 이름을 확인해 주세요.", false));
  }

  @ExceptionHandler({DataAccessException.class, RecordService.SchemaUnavailable.class})
  ResponseEntity<ApiError> dataUnavailable(RuntimeException failure) {
    LOG.warn("Record lookup unavailable cause={}", failure.getClass().getSimpleName());
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .body(ApiError.of("DATA_UNAVAILABLE", "데이터를 확인할 수 없습니다.", true));
  }

  @ExceptionHandler(SourcesUnavailable.class)
  ResponseEntity<ApiError> sourcesUnavailable(SourcesUnavailable failure) {
    LOG.warn("Source mapping unavailable reason={}", failure.getMessage());
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .body(ApiError.of("SOURCES_UNAVAILABLE", "레코드의 출처를 확인할 수 없습니다.", true));
  }
}
