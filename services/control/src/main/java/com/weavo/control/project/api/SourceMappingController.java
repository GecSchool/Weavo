package com.weavo.control.project.api;

import com.weavo.control.project.infrastructure.SourceQuery;
import com.weavo.http.ApiError;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SourceMappingController {
  private static final String ID =
      "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";
  private final SourceQuery sources;

  public SourceMappingController(SourceQuery sources) {
    this.sources = sources;
  }

  record Request(@NotNull List<@NotNull @Pattern(regexp = ID) String> projectSourceIds) {}

  @PostMapping("/internal/v1/project-sources:resolve")
  Map<String, List<SourceQuery.Mapping>> resolve(@Valid @RequestBody Request request) {
    return Map.of(
        "sources",
        sources.resolve(
            request.projectSourceIds().stream().map(UUID::fromString).distinct().toList()));
  }

  @GetMapping("/internal/v1/projects/{p}/source-mappings")
  SourceQuery.ProjectMappings mappings(@PathVariable("p") @Pattern(regexp = ID) String project) {
    return sources.mappings(UUID.fromString(project));
  }

  @ExceptionHandler({DataAccessException.class, SourceQuery.Unavailable.class})
  ResponseEntity<ApiError> unavailable() {
    return ResponseEntity.status(503)
        .body(ApiError.of("SOURCES_UNAVAILABLE", "출처 연결을 확인할 수 없습니다.", true));
  }
}
