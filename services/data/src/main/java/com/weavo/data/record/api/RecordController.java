package com.weavo.data.record.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.weavo.data.record.application.RecordService;
import com.weavo.data.record.infrastructure.SourceMappingClient.SourcesUnavailable;
import com.weavo.http.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.util.MultiValueMap;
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
  private static final Pattern FILTER =
      Pattern.compile("filter\\[([^\\[\\]]+)\\]\\[([^\\[\\]]+)\\]");

  private final RecordService records;

  public RecordController(RecordService records) {
    this.records = records;
  }

  @GetMapping
  ListResponse list(
      @PathVariable("p") UUID projectId,
      @PathVariable("v") int schemaVersion,
      @RequestParam(name = "limit", defaultValue = "100") int limit,
      @RequestParam(name = "sort_by", defaultValue = "record_id") String sortBy,
      @RequestParam(name = "sort_order", defaultValue = "asc") String sortOrder,
      @RequestParam(name = "fields", required = false) String fields,
      @RequestParam(name = "cursor", required = false) String cursor,
      @RequestParam MultiValueMap<String, String> parameters) {
    var query =
        new RecordService.ListQuery(
            conditions(parameters), sortBy, sortOrder, names(fields), limit, cursor);
    var page = records.list(projectId, schemaVersion, query);
    return new ListResponse(
        page.data(),
        new Meta(
            page.schemaVersion(),
            page.datasetRevision(),
            page.data().size(),
            page.nextCursor(),
            page.nextCursor() != null));
  }

  @GetMapping("/{r}")
  RecordResponse find(
      @PathVariable("p") UUID projectId,
      @PathVariable("v") int schemaVersion,
      @PathVariable("r") long recordId,
      @RequestParam(name = "fields", required = false) String fields) {
    return new RecordResponse(records.find(projectId, schemaVersion, recordId, names(fields)));
  }

  /** 형식이 틀린 filter 매개변수는 무시하지 않고 이름 없는 조건으로 넘겨 거절되게 한다. */
  private static List<RecordService.Condition> conditions(
      MultiValueMap<String, String> parameters) {
    var conditions = new ArrayList<RecordService.Condition>();
    parameters.forEach((name, values) -> {
      if (!name.startsWith("filter")) return;
      var match = FILTER.matcher(name);
      boolean valid = match.matches();
      for (var value : values)
        conditions.add(
            new RecordService.Condition(
                valid ? match.group(1) : "", valid ? match.group(2) : "", value));
    });
    return conditions;
  }

  /** 끝의 빈 이름도 없는 필드로 거절하도록 버리지 않고 나눈다. */
  private static List<String> names(String fields) {
    return fields == null ? null : List.of(fields.split(",", -1));
  }

  record RecordResponse(Map<String, Object> data) {}

  record ListResponse(List<Map<String, Object>> data, Meta meta) {}

  record Meta(
      @JsonProperty("schema_version") int schemaVersion,
      @JsonProperty("dataset_revision") long datasetRevision,
      @JsonProperty("returned_count") int returnedCount,
      @JsonProperty("next_cursor") String nextCursor,
      @JsonProperty("has_more") boolean hasMore) {}

  @ExceptionHandler(RecordService.VersionGone.class)
  ResponseEntity<ApiError> versionGone(RecordService.VersionGone gone, HttpServletRequest request) {
    int latest = gone.latestVersion();
    var path = request.getRequestURI().replaceFirst("/v[0-9]+/records", "/v" + latest + "/records");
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

  @ExceptionHandler(RecordService.ConditionsChanged.class)
  ResponseEntity<ApiError> conditionsChanged() {
    return restart("CURSOR_CONDITIONS_CHANGED", "조회 조건이 바뀌었습니다. 첫 페이지부터 다시 조회해 주세요.");
  }

  @ExceptionHandler(RecordService.DatasetChanged.class)
  ResponseEntity<ApiError> datasetChanged() {
    return restart("DATASET_CHANGED", "데이터가 바뀌었습니다. 첫 페이지부터 다시 조회해 주세요.");
  }

  @ExceptionHandler(RecordService.SourcesChanged.class)
  ResponseEntity<ApiError> sourcesChanged() {
    return restart("SOURCE_MAPPING_CHANGED", "출처 연결이 바뀌었습니다. 첫 페이지부터 다시 조회해 주세요.");
  }

  /** 같은 커서로는 다시 시도해도 성공하지 않는다. */
  private static ResponseEntity<ApiError> restart(String code, String message) {
    return ResponseEntity.status(HttpStatus.CONFLICT).body(ApiError.of(code, message, false));
  }

  @ExceptionHandler(RecordService.InvalidQuery.class)
  ResponseEntity<ApiError> invalidQuery(RecordService.InvalidQuery invalid) {
    return ResponseEntity.badRequest()
        .body(ApiError.of("INVALID_REQUEST", invalid.getMessage(), false));
  }

  @ExceptionHandler({
    DataAccessException.class,
    TransactionException.class,
    RecordService.SchemaUnavailable.class
  })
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
