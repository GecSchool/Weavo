package com.weavo.auth.account.api;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.weavo.auth.account.application.AccountService;
import com.weavo.auth.account.domain.AccountProfile;
import com.weavo.http.ApiError;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@RestController
public class ProfileController {
  private final AccountService accounts;

  public ProfileController(AccountService accounts) {
    this.accounts = accounts;
  }

  @GetMapping("/auth/v1/me")
  ProfileResponse me(@AuthenticationPrincipal Jwt jwt) {
    return ProfileResponse.from(accounts.me(UUID.fromString(jwt.getSubject())));
  }

  @PatchMapping("/auth/v1/me")
  ProfileResponse rename(
      @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody RenameRequest request) {
    return ProfileResponse.from(accounts.rename(UUID.fromString(jwt.getSubject()), request.name()));
  }

  record RenameRequest(@NotBlank @Size(max = 50) String name) {
    @JsonCreator
    static RenameRequest from(@JsonProperty("name") JsonNode name) {
      // 숫자와 불리언을 이름 문자열로 자동 변환하지 않는다.
      return new RenameRequest(name != null && name.isString() ? name.stringValue().strip() : null);
    }
  }

  record ProfileResponse(@JsonProperty("user_id") UUID userId, String email, String name) {
    static ProfileResponse from(AccountProfile profile) {
      return new ProfileResponse(profile.userId(), profile.email(), profile.name());
    }
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  ResponseEntity<ApiError> invalidName() {
    return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
        .body(ApiError.of("INVALID_NAME", "이름은 앞뒤 공백을 제외하고 1~50자로 입력해 주세요.", false));
  }

  @ExceptionHandler(AccountService.AccountForbidden.class)
  ResponseEntity<ApiError> forbidden() {
    return ResponseEntity.status(HttpStatus.FORBIDDEN)
        .body(ApiError.of("FORBIDDEN", "계정에 접근할 수 없습니다.", false));
  }

  @ExceptionHandler(DataAccessException.class)
  ResponseEntity<ApiError> unavailable() {
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .body(ApiError.of("ACCOUNT_UNAVAILABLE", "계정 정보를 확인할 수 없습니다.", true));
  }
}
