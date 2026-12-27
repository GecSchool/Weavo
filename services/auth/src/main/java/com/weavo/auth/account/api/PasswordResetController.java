package com.weavo.auth.account.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.weavo.auth.account.application.AccountService;
import com.weavo.http.ApiError;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PasswordResetController {
  private final AccountService accounts;

  public PasswordResetController(AccountService accounts) {
    this.accounts = accounts;
  }

  @PostMapping("/auth/v1/password-resets")
  ResponseEntity<Void> reset(@Valid @RequestBody ResetRequest request) {
    accounts.resetPassword(request.email(), request.resetToken(), request.newPassword());
    return ResponseEntity.noContent().build();
  }

  record ResetRequest(
      @NotBlank @Email @Size(max = 254) String email,
      @JsonProperty("reset_token") @NotBlank String resetToken,
      @JsonProperty("new_password") @NotNull String newPassword) {
    @Override
    public String toString() {
      return "ResetRequest[redacted]";
    }
  }

  @ExceptionHandler(AccountService.InvalidPassword.class)
  ResponseEntity<ApiError> invalidPassword() {
    return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
        .body(ApiError.of("INVALID_PASSWORD", "비밀번호는 영문, 숫자, 특수문자를 포함해 10자 이상이어야 합니다.", false));
  }

  @ExceptionHandler(AccountService.InvalidProof.class)
  ResponseEntity<ApiError> invalidProof() {
    return ResponseEntity.badRequest()
        .body(ApiError.of("INVALID_RESET_TOKEN", "비밀번호 초기화 인증을 다시 진행해 주세요.", false));
  }

  @ExceptionHandler({DataAccessException.class, TransactionException.class})
  ResponseEntity<ApiError> unavailable() {
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .body(ApiError.of("SERVICE_UNAVAILABLE", "변경 결과를 확인할 수 없습니다. 인증번호를 다시 요청해 주세요.", false));
  }
}
