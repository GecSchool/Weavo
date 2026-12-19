package com.weavo.control.project.api;

import com.weavo.control.project.application.ProjectCreationService;
import com.weavo.control.project.application.ProjectCreationService.Settings;
import com.weavo.http.ApiError;
import com.weavo.siteaccess.SiteAccess;
import com.weavo.siteaccess.SiteAccessException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ProjectCreationController {
  record CreateProject(
      @NotBlank String name,
      @NotBlank String purpose,
      @NotEmpty List<@NotBlank String> sourceUrls,
      @NotNull Boolean emailEnabled) {}

  private final ProjectCreationService projects;

  public ProjectCreationController(ProjectCreationService projects) {
    this.projects = projects;
  }

  @PostMapping("/control/v1/projects")
  public ResponseEntity<?> create(
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody CreateProject request,
      @AuthenticationPrincipal Jwt token) {
    try {
      request.sourceUrls().forEach(SiteAccess::normalizeAddress);
    } catch (SiteAccessException invalidUrl) {
      return ResponseEntity.badRequest()
          .body(ApiError.of("INVALID_REQUEST", "공개 HTTP(S) URL을 입력해 주세요.", false));
    }
    var settings =
        new Settings(
            request.name(), request.purpose(), request.sourceUrls(), request.emailEnabled());
    var project = projects.create(UUID.fromString(token.getSubject()), key, settings);
    if (project.isEmpty()) {
      return ResponseEntity.status(409)
          .body(ApiError.of("IDEMPOTENCY_CONFLICT", "같은 키로 다른 요청을 보냈습니다.", false));
    }
    return ResponseEntity.status(201).body(Map.of("project_id", project.get()));
  }
}
