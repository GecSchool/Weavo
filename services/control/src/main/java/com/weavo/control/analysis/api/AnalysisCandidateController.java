package com.weavo.control.analysis.api;

import com.weavo.control.analysis.application.AnalysisCandidateQuery;
import com.weavo.http.ApiError;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import software.amazon.awssdk.core.exception.SdkException;

@RestController
public class AnalysisCandidateController {
  private static final String ID =
      "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";
  private final AnalysisCandidateQuery query;

  public AnalysisCandidateController(AnalysisCandidateQuery query) {
    this.query = query;
  }

  @GetMapping("/control/v1/projects/{p}/analyses/{a}")
  public ResponseEntity<?> find(
      @PathVariable("p") @Pattern(regexp = ID) String project,
      @PathVariable("a") @Pattern(regexp = ID) String analysis,
      @AuthenticationPrincipal Jwt user) {
    var view =
        query.find(
            UUID.fromString(user.getSubject()),
            UUID.fromString(project),
            UUID.fromString(analysis));
    if (view.isEmpty())
      return ResponseEntity.status(404)
          .body(ApiError.of("ANALYSIS_NOT_FOUND", "분석을 찾을 수 없습니다.", false));
    return ResponseEntity.ok()
        .cacheControl(org.springframework.http.CacheControl.noStore())
        .body(view.get());
  }

  @ExceptionHandler({
    SdkException.class,
    java.io.UncheckedIOException.class,
    IllegalArgumentException.class,
    java.time.DateTimeException.class,
    tools.jackson.core.JacksonException.class
  })
  ResponseEntity<?> unavailable() {
    return ResponseEntity.status(503)
        .body(ApiError.of("SAMPLE_UNAVAILABLE", "검증 샘플을 확인할 수 없습니다.", true));
  }
}
