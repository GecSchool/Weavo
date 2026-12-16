package com.weavo.http;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

final class AccountStatusFilter extends OncePerRequestFilter {
  private final AccountAccessClient accounts;
  private final ObjectMapper mapper;

  AccountStatusFilter(AccountAccessClient accounts, ObjectMapper mapper) {
    this.accounts = accounts;
    this.mapper = mapper;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    var authentication = SecurityContextHolder.getContext().getAuthentication();
    if (!(authentication instanceof JwtAuthenticationToken bearer)) {
      chain.doFilter(request, response);
      return;
    }
    var jwt = bearer.getToken();
    UUID userId = parseUserId(jwt.getSubject());
    if (userId == null
        || jwt.getExpiresAt() == null
        || !jwt.getExpiresAt().isAfter(Instant.now())) {
      WebApiSecurity.reject(response, mapper, 401, "UNAUTHORIZED", "유효하지 않은 인증 정보입니다.");
      return;
    }
    switch (accounts.lookup(userId)) {
      case ACTIVE -> chain.doFilter(request, response);
      case UNAVAILABLE ->
          WebApiSecurity.reject(response, mapper, 503, "ACCOUNT_UNAVAILABLE", "계정 상태를 확인할 수 없습니다.");
      case BLOCKED -> WebApiSecurity.reject(response, mapper, 403, "FORBIDDEN", "접근 권한이 없습니다.");
    }
  }

  private static UUID parseUserId(String subject) {
    if (subject == null) return null;
    try {
      UUID userId = UUID.fromString(subject);
      return userId.toString().equals(subject) ? userId : null;
    } catch (IllegalArgumentException invalid) {
      return null;
    }
  }
}
