package com.weavo.http;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Collections;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.ObjectPostProcessor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class WebApiSecurity {
  @Bean
  JwtDecoder jwtDecoder(
      @Value("${weavo.auth.origin}") URI origin,
      @Value("${weavo.auth.issuer}") String issuer,
      @Value("${weavo.auth.audience}") String audience) {
    var decoder =
        NimbusJwtDecoder.withJwkSetUri(origin.resolve("/auth/v1/jwks").toString()).build();
    decoder.setJwtValidator(accessTokenValidator(issuer, audience));
    return decoder;
  }

  public static OAuth2TokenValidator<Jwt> accessTokenValidator(String issuer, String audience) {
    return new DelegatingOAuth2TokenValidator<>(
        JwtValidators.createDefaultWithIssuer(issuer),
        jwt ->
            validClaims(jwt, audience)
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token")));
  }

  private static boolean validClaims(Jwt jwt, String audience) {
    if (jwt.getExpiresAt() == null
        || !jwt.getExpiresAt().isAfter(Instant.now())
        || jwt.getAudience() == null
        || !jwt.getAudience().contains(audience)
        || jwt.getSubject() == null) return false;
    try {
      return UUID.fromString(jwt.getSubject()).toString().equals(jwt.getSubject());
    } catch (IllegalArgumentException invalid) {
      return false;
    }
  }

  public static SecurityFilterChain internalRead(
      HttpSecurity http, ObjectMapper mapper, String path, String token) throws Exception {
    return internal(
        http,
        mapper,
        PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, path),
        token);
  }

  public static SecurityFilterChain internal(
      HttpSecurity http, ObjectMapper mapper, RequestMatcher endpoint, String token)
      throws Exception {
    return http.securityMatcher(endpoint)
        .csrf(csrf -> csrf.ignoringRequestMatchers(endpoint))
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(rules ->
            rules
                .anyRequest()
                .access((authentication, context) -> {
                  var values = Collections.list(context.getRequest().getHeaders("Authorization"));
                  return new AuthorizationDecision(
                      !token.isBlank()
                          && values.size() == 1
                          && MessageDigest.isEqual(
                              ("Bearer " + token).getBytes(StandardCharsets.UTF_8),
                              values.getFirst().getBytes(StandardCharsets.UTF_8)));
                }))
        .exceptionHandling(errors ->
            errors.authenticationEntryPoint(
                (req, res, err) -> reject(res, mapper, 401, "UNAUTHORIZED", "서비스 인증이 필요합니다.")))
        .build();
  }

  public static SecurityFilterChain webApi(HttpSecurity http, ObjectMapper mapper)
      throws Exception {
    var entryPoint = new BearerTokenAuthenticationEntryPoint();
    AuthenticationEntryPoint unauthorized =
        (request, response, failure) -> {
          if (failure instanceof AuthenticationServiceException) {
            reject(response, mapper, 503, "JWKS_UNAVAILABLE", "인증 키를 확인할 수 없습니다.");
            return;
          }
          entryPoint.commence(request, response, failure);
          reject(response, mapper, 401, "UNAUTHORIZED", "인증이 필요합니다.");
        };
    http.sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(rules ->
            rules
                .requestMatchers(request ->
                    request.getDispatcherType() == DispatcherType.ERROR
                        && "/error".equals(request.getRequestURI()))
                .permitAll()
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
        .oauth2ResourceServer(server ->
            server
                .jwt(Customizer.withDefaults())
                .authenticationEntryPoint(unauthorized)
                .withObjectPostProcessor(
                    new ObjectPostProcessor<BearerTokenAuthenticationFilter>() {
                      @Override
                      public <T extends BearerTokenAuthenticationFilter> T postProcess(T filter) {
                        filter.setAuthenticationFailureHandler(unauthorized::commence);
                        return filter;
                      }
                    }));
    return http.build();
  }

  public static void reject(
      HttpServletResponse response, ObjectMapper mapper, int status, String code, String message)
      throws IOException {
    response.setStatus(status);
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    mapper.writeValue(
        response.getOutputStream(), ApiError.of(code, message, status == 503 || status == 429));
  }
}
