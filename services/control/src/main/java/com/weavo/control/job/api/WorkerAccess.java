package com.weavo.control.job.api;

import com.weavo.http.WebApiSecurity;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class WorkerAccess {
  static final String KIND = "weavo.worker.kind";

  @Bean
  @Order(2)
  SecurityFilterChain workerApi(
      HttpSecurity http,
      ObjectMapper json,
      @Value("${WEAVO_ANALYSIS_SERVICE_TOKEN:}") String analysis,
      @Value("${WEAVO_CRAWLER_SERVICE_TOKEN:}") String crawler)
      throws Exception {
    if (!analysis.isBlank() && analysis.equals(crawler))
      throw new IllegalArgumentException("Configure separate worker credentials");
    return http.securityMatcher("/internal/v1/jobs/**")
        .csrf(csrf -> csrf.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(rules ->
            rules
                .requestMatchers(
                    org.springframework.http.HttpMethod.POST,
                    "/internal/v1/jobs/{job}/attempts:claim",
                    "/internal/v1/jobs/{job}/attempts/{attempt}:heartbeat")
                .access((auth, ctx) -> {
                  var request = ctx.getRequest();
                  var headers = Collections.list(request.getHeaders("Authorization"));
                  if (headers.size() != 1) return new AuthorizationDecision(false);
                  String kind = null;
                  if (matches(headers.getFirst(), analysis)) kind = "ANALYSIS";
                  if (matches(headers.getFirst(), crawler)) kind = "COLLECTION";
                  if (kind != null) request.setAttribute(KIND, kind);
                  return new AuthorizationDecision(kind != null);
                })
                .anyRequest()
                .denyAll())
        .exceptionHandling(errors ->
            errors.authenticationEntryPoint((req, res, err) ->
                WebApiSecurity.reject(res, json, 401, "UNAUTHORIZED", "서비스 인증이 필요합니다.")))
        .build();
  }

  private static boolean matches(String header, String token) {
    return !token.isBlank()
        && MessageDigest.isEqual(
            header.getBytes(StandardCharsets.UTF_8),
            ("Bearer " + token).getBytes(StandardCharsets.UTF_8));
  }
}
