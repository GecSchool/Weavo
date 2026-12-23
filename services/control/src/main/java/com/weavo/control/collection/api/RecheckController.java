package com.weavo.control.collection.api;

import com.weavo.control.collection.application.RecheckRequests;
import com.weavo.control.collection.application.RecheckRequests.Accepted;
import com.weavo.control.collection.application.RecheckRequests.Rejection;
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
public class RecheckController {
  private static final String UUID_V4 =
      "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";
  private final RecheckRequests requests;

  public RecheckController(RecheckRequests requests) {
    this.requests = requests;
  }

  @PostMapping("/control/v1/projects/{p}/sources/{s}/recheck")
  public ResponseEntity<?> recheck(
      @PathVariable("p") @Pattern(regexp = UUID_V4) String project,
      @PathVariable("s") @Pattern(regexp = UUID_V4) String source,
      @AuthenticationPrincipal Jwt token) {
    return switch (requests.request(
        UUID.fromString(token.getSubject()), UUID.fromString(project), UUID.fromString(source))) {
      case Accepted accepted ->
          ResponseEntity.accepted()
              .body(Map.of("job_id", accepted.jobId(), "analysis_id", accepted.analysisId()));
      case Rejection.PROJECT_NOT_FOUND ->
          ResponseEntity.status(404)
              .body(ApiError.of("PROJECT_NOT_FOUND", "프로젝트를 찾을 수 없습니다.", false));
      case Rejection.PROJECT_SOURCE_NOT_FOUND ->
          ResponseEntity.status(404)
              .body(ApiError.of("PROJECT_SOURCE_NOT_FOUND", "프로젝트 출처를 찾을 수 없습니다.", false));
      case Rejection.INVALID_STATE ->
          ResponseEntity.status(409)
              .body(ApiError.of("INVALID_PROJECT_STATE", "재확인할 수 있는 0건 문제와 승인 설정이 필요합니다.", false));
    };
  }
}
