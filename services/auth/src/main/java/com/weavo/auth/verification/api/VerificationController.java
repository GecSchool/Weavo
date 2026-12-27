package com.weavo.auth.verification.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.weavo.auth.verification.application.VerificationService;
import com.weavo.http.ApiError;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.concurrent.RejectedExecutionException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mail.MailException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/auth/v1")
public class VerificationController {
  private final VerificationService service;

  public VerificationController(VerificationService service) {
    this.service = service;
  }

  @PostMapping("/email-verifications")
  ResponseEntity<Void> issue(@Valid @RequestBody IssueRequest request) {
    service.issue(request.email());
    return ResponseEntity.accepted().build();
  }

  @PostMapping("/email-verifications/confirm")
  ResponseEntity<ProofResponse> confirm(@Valid @RequestBody ConfirmRequest request) {
    String proof = service.confirm(request.email(), request.code().stringValue());
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new ProofResponse(proof));
  }

  @PostMapping("/password-reset-requests")
  ResponseEntity<Void> sendReset(@Valid @RequestBody IssueRequest request) {
    service.sendReset(request.email());
    return ResponseEntity.accepted().build();
  }

  @PostMapping("/password-reset-requests/confirm")
  ResponseEntity<ResetProof> confirmReset(@Valid @RequestBody ConfirmRequest request) {
    var proof = service.confirmReset(request.email(), request.code().stringValue());
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new ResetProof(proof));
  }

  record ResetProof(@JsonProperty("reset_token") String resetToken) {
    @Override
    public String toString() {
      return "ResetProof[redacted]";
    }
  }

  record IssueRequest(@NotBlank @Email @Size(max = 254) String email) {}

  record ConfirmRequest(@NotBlank @Email @Size(max = 254) String email, JsonNode code) {
    // 숫자 타입을 문자열로 자동 변환하면 선행 0을 구분할 수 없다.
    @AssertTrue
    public boolean isSixDigits() {
      return code != null && code.isString() && code.stringValue().matches("[0-9]{6}");
    }
  }

  record ProofResponse(@JsonProperty("verification_token") String verificationToken) {}

  @ExceptionHandler(VerificationService.InvalidCode.class)
  ResponseEntity<ApiError> invalidCode() {
    return ResponseEntity.badRequest()
        .body(ApiError.of("INVALID_CODE", "인증번호가 올바르지 않거나 만료되었습니다.", false));
  }

  @ExceptionHandler(VerificationService.TooManyRequests.class)
  ResponseEntity<ApiError> rateLimited() {
    return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
        .body(ApiError.of("RATE_LIMITED", "잠시 후 다시 요청해 주세요.", true));
  }

  @ExceptionHandler(VerificationService.Superseded.class)
  ResponseEntity<ApiError> superseded() {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(ApiError.of("CODE_SUPERSEDED", "인증번호가 만료되었거나 새로 발급되었습니다.", false));
  }

  @ExceptionHandler({
    MailException.class,
    DataAccessException.class,
    RejectedExecutionException.class
  })
  ResponseEntity<ApiError> unavailable() {
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .body(ApiError.of("SERVICE_UNAVAILABLE", "이메일 인증을 처리할 수 없습니다. 잠시 후 다시 시도해 주세요.", true));
  }
}
