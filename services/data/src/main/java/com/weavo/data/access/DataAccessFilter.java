package com.weavo.data.access;

import static com.weavo.http.WebApiSecurity.reject;

import com.weavo.data.access.ProjectAccessClient.Scope;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

final class DataAccessFilter extends OncePerRequestFilter {
  private static final String ROOT = "/api/projects/{project}";
  private static final RequestMatcher RECORDS =
      PathPatternRequestMatcher.withDefaults().matcher(ROOT + "/v{version:[0-9]+}/records");
  private static final RequestMatcher RECORD =
      PathPatternRequestMatcher.withDefaults()
          .matcher(ROOT + "/v{version:[0-9]+}/records/{record:[0-9]+}");
  private static final RequestMatcher KEYS =
      PathPatternRequestMatcher.withDefaults().matcher(ROOT + "/keys");
  private static final RequestMatcher KEY =
      PathPatternRequestMatcher.withDefaults().matcher(ROOT + "/keys/{id}");
  private final ObjectMapper mapper;
  private final ProjectKeys keys;
  private final KeyUsage usage;
  private final ProjectAccessClient control;

  DataAccessFilter(
      ObjectMapper mapper, ProjectKeys keys, KeyUsage usage, ProjectAccessClient control) {
    this.mapper = mapper;
    this.keys = keys;
    this.usage = usage;
    this.control = control;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws IOException, ServletException {
    if ("/actuator/health".equals(request.getRequestURI())) {
      chain.doFilter(request, response);
      return;
    }
    var headers = Collections.list(request.getHeaders("X-API-Key"));
    var auth = SecurityContextHolder.getContext().getAuthentication();
    if (headers.size() > 1 || (!headers.isEmpty() && request.getHeader("Authorization") != null)) {
      reject(response, mapper, 400, "INVALID_REQUEST", "인증 수단을 하나만 사용해 주세요.");
      return;
    }
    if (headers.isEmpty() && !(auth instanceof JwtAuthenticationToken)) {
      reject(response, mapper, 401, "UNAUTHORIZED", "인증이 필요합니다.");
      return;
    }

    var route = route(request);
    if (route == null || (!headers.isEmpty() && route.scope() != Scope.READ)) {
      reject(response, mapper, 403, "FORBIDDEN", "허용되지 않은 요청입니다.");
      return;
    }
    UUID project;
    try {
      project = UUID.fromString(route.project());
      if (!project.toString().equals(route.project())
          || project.version() != 4
          || project.variant() != 2) throw new IllegalArgumentException();
    } catch (IllegalArgumentException invalid) {
      reject(response, mapper, 400, "INVALID_REQUEST", "프로젝트 식별자를 확인해 주세요.");
      return;
    }

    if (auth instanceof JwtAuthenticationToken bearer) {
      var userId = UUID.fromString(bearer.getToken().getSubject());
      if (!allowed(response, control.forUser(project, userId, route.scope()))) return;
    } else if (!authorizeKey(response, project, headers.getFirst())) return;
    chain.doFilter(request, response);
  }

  private boolean authorizeKey(HttpServletResponse response, UUID project, String secret)
      throws IOException {
    try {
      var key = keys.findActiveKey(project, secret);
      if (key.isEmpty()) {
        reject(response, mapper, 401, "UNAUTHORIZED", "유효하지 않은 키입니다.");
        return false;
      }
      UUID keyId = key.get();
      long wait = usage.retryAfterSeconds(keyId);
      if (wait > 0) {
        response.setHeader("Retry-After", Long.toString(wait));
        reject(response, mapper, 429, "RATE_LIMITED", "호출 한도를 초과했습니다.");
        return false;
      }
      if (!allowed(response, control.forKey(project, keyId))) return false;
      usage.recordUse(keyId);
      var context = SecurityContextHolder.createEmptyContext();
      context.setAuthentication(
          UsernamePasswordAuthenticationToken.authenticated(
              new KeyPrincipal(project, keyId), null, List.of()));
      SecurityContextHolder.setContext(context);
      return true;
    } catch (DataAccessException unavailable) {
      reject(response, mapper, 503, "KEY_UNAVAILABLE", "키 상태를 확인할 수 없습니다.");
      return false;
    }
  }

  private boolean allowed(HttpServletResponse response, ProjectAccessClient.Result decision)
      throws IOException {
    switch (decision) {
      case ALLOWED -> {
        return true;
      }
      case DENIED -> reject(response, mapper, 403, "FORBIDDEN", "프로젝트 접근 권한이 없습니다.");
      case UNAVAILABLE -> reject(response, mapper, 503, "ACCESS_UNAVAILABLE", "권한을 확인할 수 없습니다.");
    }
    return false;
  }

  private static Route route(HttpServletRequest request) {
    var method = request.getMethod();
    if ("GET".equals(method)) {
      for (var path : List.of(RECORDS, RECORD)) {
        var match = path.matcher(request);
        if (match.isMatch()) return new Route(match.getVariables().get("project"), Scope.READ);
      }
    }
    if (("GET".equals(method) || "POST".equals(method)) && KEYS.matches(request))
      return new Route(KEYS.matcher(request).getVariables().get("project"), Scope.MANAGE);
    if ("DELETE".equals(method) && KEY.matches(request))
      return new Route(KEY.matcher(request).getVariables().get("project"), Scope.MANAGE);
    return null;
  }

  private record Route(String project, Scope scope) {}

  record KeyPrincipal(UUID projectId, UUID keyId) {}
}
