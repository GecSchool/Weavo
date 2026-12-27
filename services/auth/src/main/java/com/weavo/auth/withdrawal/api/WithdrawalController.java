package com.weavo.auth.withdrawal.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.weavo.auth.account.application.AccountStatusService;
import com.weavo.auth.withdrawal.application.WithdrawalService;
import com.weavo.auth.withdrawal.infrastructure.ControlCleanupClient;
import com.weavo.http.ApiError;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
public class WithdrawalController {
  private static final String ID =
      "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}";
  private final WithdrawalService service;

  public WithdrawalController(WithdrawalService service) {
    this.service = service;
  }

  @DeleteMapping("/auth/v1/me")
  ResponseEntity<Receipt> withdraw(@AuthenticationPrincipal Jwt jwt) {
    UUID job = service.start(UUID.fromString(jwt.getSubject()));
    return ResponseEntity.accepted().body(new Receipt(job, "ACCEPTED"));
  }

  record Receipt(@JsonProperty("job_id") UUID jobId, String status) {}

  @PostMapping("/internal/v1/account-deletions/{jobId}/complete")
  ResponseEntity<Void> complete(
      @PathVariable("jobId") @Pattern(regexp = ID) String jobId,
      @Valid @RequestBody Notice notice) {
    service.complete(
        UUID.fromString(notice.owner()),
        UUID.fromString(jobId),
        "FAILED".equals(notice.status()) ? notice.error().path("code").stringValue() : null);
    return ResponseEntity.noContent().build();
  }

  record Notice(
      @JsonProperty("owner_id") @NotNull @Pattern(regexp = ID) String owner,
      @NotNull String status,
      @JsonProperty(required = true) JsonNode error) {
    @AssertTrue
    public boolean isConsistent() {
      if ("SUCCEEDED".equals(status)) return error == null || error.isNull();
      return "FAILED".equals(status)
          && error != null
          && error.isObject()
          && error.path("code").isString()
          && error.path("code").stringValue().matches("[A-Za-z0-9_.-]{1,128}");
    }
  }

  @ExceptionHandler(AccountStatusService.InactiveAccount.class)
  ResponseEntity<ApiError> inactive() {
    return ResponseEntity.status(403).body(ApiError.of("FORBIDDEN", "접근할 수 없는 계정입니다.", false));
  }

  @ExceptionHandler(ControlCleanupClient.Rejected.class)
  ResponseEntity<ApiError> rejected() {
    return ResponseEntity.status(409)
        .body(ApiError.of("CLEANUP_REJECTED", "탈퇴 신청이 접수되지 않았습니다.", false));
  }

  @ExceptionHandler(WithdrawalService.Conflict.class)
  ResponseEntity<ApiError> conflict() {
    return ResponseEntity.status(409)
        .body(ApiError.of("CLEANUP_CONFLICT", "정리 작업을 확인해 주세요.", false));
  }

  @ExceptionHandler({
    ControlCleanupClient.Unavailable.class,
    DataAccessException.class,
    TransactionException.class
  })
  ResponseEntity<ApiError> unavailable() {
    return ResponseEntity.status(503)
        .body(ApiError.of("CLEANUP_UNAVAILABLE", "탈퇴 처리 상태를 다시 확인해 주세요.", true));
  }
}
