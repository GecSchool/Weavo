package com.weavo.control.project.api;

import com.weavo.control.project.application.ProjectAccess;
import com.weavo.http.ApiError;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ProjectAccessController {
  private final ProjectAccess access;

  public ProjectAccessController(ProjectAccess access) {
    this.access = access;
  }

  @GetMapping("/internal/v1/projects/{p}/access")
  public ResponseEntity<?> check(
      @PathVariable("p") UUID project,
      @RequestHeader("X-Principal-Type") ProjectAccess.Principal type,
      @RequestHeader("X-Principal-Id") UUID principal,
      @RequestHeader("X-Access-Scope") ProjectAccess.Scope scope) {
    return switch (access.check(project, type, principal, scope)) {
      case ALLOWED -> ResponseEntity.ok(Map.of("project_id", project, "allowed", true));
      case DENIED ->
          ResponseEntity.status(403).body(ApiError.of("FORBIDDEN", "프로젝트 접근 권한이 없습니다.", false));
      case UNAVAILABLE ->
          ResponseEntity.status(503)
              .body(ApiError.of("ACCESS_UNAVAILABLE", "권한을 확인할 수 없습니다.", true));
    };
  }
}
