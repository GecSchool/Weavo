package com.weavo.http;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class WebApiSecurity {
  @Bean
  JwtDecoder jwtDecoder(@Value("${weavo.auth.origin}") URI origin) {
    return NimbusJwtDecoder.withJwkSetUri(origin.resolve("/auth/v1/jwks").toString()).build();
  }

  @Bean
  AccountAccessClient accountAccessClient(
      @Value("${weavo.auth.origin}") URI origin,
      @Value("${weavo.auth.service-token:}") String token) {
    return new AccountAccessClient(origin, token);
  }

  @Bean
  SecurityFilterChain webApi(HttpSecurity http, ObjectMapper mapper, AccountAccessClient accounts)
      throws Exception {
    var entryPoint = new BearerTokenAuthenticationEntryPoint();
    AuthenticationEntryPoint unauthorized =
        (request, response, failure) -> {
          entryPoint.commence(request, response, failure);
          reject(response, mapper, 401, "UNAUTHORIZED", "인증이 필요합니다.");
        };
    http.sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(rules ->
            rules
                .requestMatchers("/actuator/health")
                .permitAll()
                .requestMatchers("/internal/**")
                .denyAll()
                .anyRequest()
                .authenticated())
        .exceptionHandling(errors ->
            errors
                .authenticationEntryPoint(unauthorized)
                .accessDeniedHandler((request, response, error) ->
                    reject(response, mapper, 403, "FORBIDDEN", "접근 권한이 없습니다.")))
        .oauth2ResourceServer(
            server -> server.jwt(Customizer.withDefaults()).authenticationEntryPoint(unauthorized))
        .addFilterAfter(new AccountStatusFilter(accounts, mapper), AuthorizationFilter.class);
    return http.build();
  }

  static void reject(
      HttpServletResponse response, ObjectMapper mapper, int status, String code, String message)
      throws IOException {
    response.setStatus(status);
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    mapper.writeValue(response.getOutputStream(), ApiError.of(code, message, status == 503));
  }
}
