package com.weavo.auth.session.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.weavo.auth.session.application.SessionService;
import com.weavo.auth.session.infrastructure.TokenIssuer;
import com.weavo.http.ApiError;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.cors.CorsConfiguration;

@RestController
public class SessionController {
  private final SessionService sessions;
  private final CorsConfiguration loginCors;

  public SessionController(SessionService sessions, CorsConfiguration loginCors) {
    this.sessions = sessions;
    this.loginCors = loginCors;
  }

  @PostMapping("/auth/v1/login")
  ResponseEntity<LoginResponse> login(
      @Valid @RequestBody LoginRequest request,
      @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin) {
    var session = sessions.login(request.email(), request.password());
    var cookie =
        ResponseCookie.from("weavo_refresh", session.refreshCookie())
            .httpOnly(true)
            .secure(true)
            .sameSite(loginCors.checkOrigin(origin) == null ? "Lax" : "None")
            .path("/auth/v1")
            .maxAge(session.lifetime())
            .build();
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .header(HttpHeaders.SET_COOKIE, cookie.toString())
        .body(new LoginResponse(session.accessToken(), session.csrfToken()));
  }

  record LoginRequest(@NotBlank @Email @Size(max = 254) String email, @NotNull String password) {
    @Override
    public String toString() {
      return "LoginRequest[redacted]";
    }
  }

  record LoginResponse(
      @JsonProperty("access_token") String accessToken,
      @JsonProperty("csrf_token") String csrfToken) {
    @Override
    public String toString() {
      return "LoginResponse[redacted]";
    }
  }

  @ExceptionHandler(SessionService.InvalidCredentials.class)
  ResponseEntity<ApiError> invalidCredentials() {
    return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
        .body(ApiError.of("INVALID_CREDENTIALS", "이메일 또는 비밀번호를 확인해 주세요.", false));
  }

  @ExceptionHandler({
    DataAccessException.class,
    TransactionException.class,
    TokenIssuer.Unavailable.class
  })
  ResponseEntity<ApiError> unavailable() {
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .body(ApiError.of("SERVICE_UNAVAILABLE", "지금은 로그인할 수 없습니다. 잠시 후 다시 시도해 주세요.", true));
  }
}
