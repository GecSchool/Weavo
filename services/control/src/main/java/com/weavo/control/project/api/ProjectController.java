package com.weavo.control.project.api;

import com.weavo.control.project.application.ProjectService;
import com.weavo.http.ApiError;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ProjectController {
  private static final String UUID_V4 =
      "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";
  private final ProjectService projects;

  public ProjectController(ProjectService projects) {
    this.projects = projects;
  }

  @GetMapping("/control/v1/projects")
  public Map<String, List<ProjectSummary>> list(@AuthenticationPrincipal Jwt token) {
    var owned = projects.list(UUID.fromString(token.getSubject()));
    return Map.of("projects", owned.stream().map(ProjectSummary::from).toList());
  }

  @GetMapping("/control/v1/projects/{p}")
  public ResponseEntity<?> find(
      @PathVariable("p") @Pattern(regexp = UUID_V4) String id, @AuthenticationPrincipal Jwt token) {
    var project = projects.find(UUID.fromString(id), UUID.fromString(token.getSubject()));
    if (project.isEmpty()) {
      return notFound();
    }
    return ResponseEntity.ok(ProjectResponse.from(project.get()));
  }

  @org.springframework.web.bind.annotation.PatchMapping("/control/v1/projects/{p}")
  public ResponseEntity<?> update(
      @PathVariable("p") @Pattern(regexp = UUID_V4) String id,
      @AuthenticationPrincipal Jwt token,
      @org.springframework.web.bind.annotation.RequestBody tools.jackson.databind.JsonNode body) {
    var name = body.path("name");
    var enabled = body.path("email_enabled");
    if (!body.isObject()
        || body.isEmpty()
        || body.size() != (body.has("name") ? 1 : 0) + (body.has("email_enabled") ? 1 : 0)
        || (body.has("name")
            && (!name.isString()
                || name.stringValue().isBlank()
                || name.stringValue().indexOf(0) >= 0))
        || (body.has("email_enabled") && !enabled.isBoolean())) {
      return ResponseEntity.badRequest()
          .body(ApiError.of("INVALID_REQUEST", "이름과 이메일 알림 설정만 변경할 수 있습니다.", false));
    }
    var project =
        projects.update(
            UUID.fromString(id),
            UUID.fromString(token.getSubject()),
            name.stringValue(),
            enabled.isBoolean() ? enabled.booleanValue() : null);
    if (project.isEmpty()) return notFound();
    return ResponseEntity.ok(ProjectResponse.from(project.get()));
  }

  @GetMapping("/control/v1/projects/{p}/sources")
  public ResponseEntity<?> sources(
      @PathVariable("p") @Pattern(regexp = UUID_V4) String id, @AuthenticationPrincipal Jwt token) {
    var project = projects.find(UUID.fromString(id), UUID.fromString(token.getSubject()));
    if (project.isEmpty()) return notFound();
    return ResponseEntity.ok(Map.of("sources", project.get().sources()));
  }

  private static ResponseEntity<ApiError> notFound() {
    return ResponseEntity.status(404)
        .body(ApiError.of("PROJECT_NOT_FOUND", "프로젝트를 찾을 수 없습니다.", false));
  }
}
