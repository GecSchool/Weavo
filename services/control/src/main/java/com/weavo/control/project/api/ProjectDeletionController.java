package com.weavo.control.project.api;

import com.weavo.control.project.application.ProjectDeletions;
import com.weavo.http.ApiError;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
public class ProjectDeletionController {
  private final ProjectDeletions deletions;

  public ProjectDeletionController(ProjectDeletions deletions) {
    this.deletions = deletions;
  }

  record AccountDeletion(@NotNull UUID ownerId) {}

  @DeleteMapping("/control/v1/projects/{p}")
  public ResponseEntity<?> delete(
      @AuthenticationPrincipal Jwt user, @PathVariable UUID p, @RequestParam boolean confirm) {
    if (!confirm)
      return ResponseEntity.badRequest()
          .body(ApiError.of("CONFIRMATION_REQUIRED", "프로젝트 삭제를 확인해 주세요.", false));
    return deletions
        .delete(UUID.fromString(user.getSubject()), p)
        .<ResponseEntity<?>>map(job -> ResponseEntity.accepted().body(Map.of("job_id", job)))
        .orElseGet(() ->
            ResponseEntity.status(404)
                .body(ApiError.of("PROJECT_NOT_FOUND", "프로젝트를 찾을 수 없습니다.", false)));
  }

  @PostMapping("/internal/v1/account-deletions")
  public ResponseEntity<?> withdraw(@Valid @RequestBody AccountDeletion request) {
    return ResponseEntity.accepted()
        .body(Map.of("job_id", deletions.withdraw(request.ownerId()), "status", "ACCEPTED"));
  }
}
