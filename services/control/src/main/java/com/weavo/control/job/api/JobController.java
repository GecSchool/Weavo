package com.weavo.control.job.api;

import com.weavo.control.job.application.JobQueryService;
import com.weavo.http.ApiError;
import jakarta.validation.constraints.Pattern;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class JobController {
  private static final String UUID_V4 =
      "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";
  private final JobQueryService jobs;

  public JobController(JobQueryService jobs) {
    this.jobs = jobs;
  }

  @GetMapping("/control/v1/projects/{p}/jobs")
  public ResponseEntity<?> list(
      @PathVariable("p") @Pattern(regexp = UUID_V4) String project,
      @RequestParam(name = "project_source_id", required = false) @Pattern(regexp = UUID_V4)
          String source,
      @AuthenticationPrincipal Jwt token) {
    var result =
        jobs.list(
            UUID.fromString(project),
            source == null ? null : UUID.fromString(source),
            UUID.fromString(token.getSubject()));
    if (result.isEmpty()) {
      return ResponseEntity.status(404)
          .body(
              source == null
                  ? ApiError.of("PROJECT_NOT_FOUND", "프로젝트를 찾을 수 없습니다.", false)
                  : ApiError.of("PROJECT_SOURCE_NOT_FOUND", "프로젝트 출처를 찾을 수 없습니다.", false));
    }
    return ResponseEntity.ok(Map.of("jobs", result.get()));
  }

  @GetMapping("/control/v1/jobs/{j}")
  public ResponseEntity<?> find(
      @PathVariable("j") @Pattern(regexp = UUID_V4) String job,
      @RequestParam("project_id") @Pattern(regexp = UUID_V4) String project,
      @AuthenticationPrincipal Jwt token) {
    var result =
        jobs.find(
            UUID.fromString(project), UUID.fromString(job), UUID.fromString(token.getSubject()));
    if (result.isEmpty()) {
      return ResponseEntity.status(404).body(ApiError.of("JOB_NOT_FOUND", "작업을 찾을 수 없습니다.", false));
    }
    return ResponseEntity.ok(result.get());
  }
}
