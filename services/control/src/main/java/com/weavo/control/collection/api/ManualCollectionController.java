package com.weavo.control.collection.api;

import com.weavo.control.collection.application.ManualRequests;
import com.weavo.control.collection.application.ManualRequests.Accepted;
import com.weavo.control.collection.application.ManualRequests.Rejection;
import com.weavo.http.ApiError;
import jakarta.validation.constraints.Pattern;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ManualCollectionController {
  private static final String UUID_V4 =
      "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";
  private final ManualRequests requests;

  public ManualCollectionController(ManualRequests requests) {
    this.requests = requests;
  }

  @PostMapping({"/control/v1/projects/{p}/collect", "/control/v1/projects/{p}/sources/{s}/collect"})
  public ResponseEntity<?> collect(
      @PathVariable("p") @Pattern(regexp = UUID_V4) String project,
      @PathVariable(name = "s", required = false) @Pattern(regexp = UUID_V4) String source,
      @AuthenticationPrincipal Jwt token) {
    var result =
        requests.request(
            UUID.fromString(token.getSubject()),
            UUID.fromString(project),
            source == null ? null : UUID.fromString(source));
    return switch (result) {
      case Accepted accepted ->
          ResponseEntity.accepted().body(Map.of("job_id", accepted.jobId(), "status", "ACCEPTED"));
      case Rejection.NO_ACTIVE_SOURCES ->
          ResponseEntity.status(409).body(Map.of("code", "NO_ACTIVE_SOURCES"));
      case Rejection.PROJECT_NOT_FOUND ->
          ResponseEntity.status(404)
              .body(ApiError.of("PROJECT_NOT_FOUND", "프로젝트를 찾을 수 없습니다.", false));
      case Rejection.PROJECT_SOURCE_NOT_FOUND ->
          ResponseEntity.status(404)
              .body(ApiError.of("PROJECT_SOURCE_NOT_FOUND", "프로젝트 출처를 찾을 수 없습니다.", false));
    };
  }
}
