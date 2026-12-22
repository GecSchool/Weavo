package com.weavo.auth.account.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.weavo.auth.account.application.AccountService;
import com.weavo.http.ApiError;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SignupController {
  private final AccountService accounts;

  public SignupController(AccountService accounts) {
    this.accounts = accounts;
  }

  @PostMapping("/auth/v1/signup")
  ResponseEntity<SignupResponse> signup(@Valid @RequestBody SignupRequest request) {
    UUID userId = accounts.signup(request.email(), request.password(), request.verificationToken());
    return ResponseEntity.status(HttpStatus.CREATED).body(new SignupResponse(userId));
  }

  record SignupRequest(
      @NotBlank @Email @Size(max = 254) String email,
      @NotNull String password,
      @JsonProperty("verification_token") @NotBlank String verificationToken) {
    @Override
    public String toString() {
      return "SignupRequest[redacted]";
    }
  }

  record SignupResponse(@JsonProperty("user_id") UUID userId) {}

  @ExceptionHandler(AccountService.InvalidPassword.class)
  ResponseEntity<ApiError> invalidPassword() {
    return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
        .body(ApiError.of("INVALID_PASSWORD", "비밀번호는 영문, 숫자, 특수문자를 포함해 10자 이상이어야 합니다.", false));
  }

  @ExceptionHandler(AccountService.InvalidProof.class)
  ResponseEntity<ApiError> invalidProof() {
    return ResponseEntity.badRequest()
        .body(ApiError.of("INVALID_VERIFICATION_TOKEN", "이메일 인증을 다시 진행해 주세요.", false));
  }

  @ExceptionHandler(AccountService.DuplicateEmail.class)
  ResponseEntity<ApiError> duplicateEmail() {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(ApiError.of("EMAIL_ALREADY_EXISTS", "이미 가입한 이메일입니다.", false));
  }

  @ExceptionHandler(DataAccessException.class)
  ResponseEntity<ApiError> unavailable() {
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .body(
            ApiError.of(
                "SERVICE_UNAVAILABLE", "가입 결과를 확인할 수 없습니다. 로그인하거나 이메일을 다시 인증해 주세요.", false));
  }
}
