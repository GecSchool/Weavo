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
import java.time.Duration;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.cors.CorsConfiguration;

@RestController
public class SessionController {
  private final SessionService sessions;
  private final CorsConfiguration sessionCors;

  public SessionController(SessionService sessions, CorsConfiguration sessionCors) {
    this.sessions = sessions;
    this.sessionCors = sessionCors;
  }

  @PostMapping("/auth/v1/login")
  ResponseEntity<LoginResponse> login(
      @Valid @RequestBody LoginRequest request,
      @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin) {
    return sessionResponse(sessions.login(request.email(), request.password()), origin);
  }

  @GetMapping("/auth/v1/csrf")
  ResponseEntity<CsrfResponse> csrf(
      @CookieValue(value = "weavo_refresh", required = false) String cookie,
      @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin,
      @RequestHeader(value = "Sec-Fetch-Site", required = false) String fetchSite) {
    // 교차 출처는 CORS 필터가 검증한다. 같은 출처의 GET에는 Origin이 생략될 수 있다.
    if (origin == null
        ? !"same-origin".equals(fetchSite)
        : origin.isBlank() || "null".equals(origin)) {
      throw new SessionService.InvalidCsrf();
    }
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(new CsrfResponse(sessions.csrf(cookie)));
  }

  @PostMapping("/auth/v1/refresh")
  ResponseEntity<LoginResponse> refresh(
      @CookieValue(value = "weavo_refresh", required = false) String cookie,
      @RequestHeader(value = "X-CSRF-Token", required = false) String csrf,
      @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin) {
    return sessionResponse(sessions.refresh(cookie, csrf), origin);
  }

  @PostMapping("/auth/v1/logout")
  ResponseEntity<Void> logout(
      @CookieValue(value = "weavo_refresh", required = false) String cookie,
      @RequestHeader(value = "X-CSRF-Token", required = false) String csrf,
      @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin) {
    sessions.logout(cookie, csrf);
    return ResponseEntity.noContent()
        .cacheControl(CacheControl.noStore())
        .header(HttpHeaders.SET_COOKIE, refreshCookie("", Duration.ZERO, origin).toString())
        .build();
  }

  private ResponseCookie refreshCookie(String value, Duration lifetime, String origin) {
    return ResponseCookie.from("weavo_refresh", value)
        .httpOnly(true)
        .secure(true)
        .sameSite(sessionCors.checkOrigin(origin) == null ? "Lax" : "None")
        .path("/auth/v1")
        .maxAge(lifetime)
        .build();
  }

  private ResponseEntity<LoginResponse> sessionResponse(
      SessionService.Login session, String origin) {
    var cookie = refreshCookie(session.refreshCookie(), session.lifetime(), origin);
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

  record CsrfResponse(@JsonProperty("csrf_token") String csrfToken) {
    @Override
    public String toString() {
      return "CsrfResponse[redacted]";
    }
  }

  @ExceptionHandler(SessionService.InvalidSession.class)
  ResponseEntity<ApiError> invalidSession() {
    return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
        .body(ApiError.of("INVALID_SESSION", "다시 로그인해 주세요.", false));
  }

  @ExceptionHandler(SessionService.InvalidCsrf.class)
  ResponseEntity<ApiError> invalidCsrf() {
    return ResponseEntity.status(HttpStatus.FORBIDDEN)
        .body(ApiError.of("INVALID_CSRF", "요청 출처 또는 CSRF 값을 확인해 주세요.", false));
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
        .body(ApiError.of("SERVICE_UNAVAILABLE", "지금은 인증을 처리할 수 없습니다. 잠시 후 다시 시도해 주세요.", true));
  }
}
