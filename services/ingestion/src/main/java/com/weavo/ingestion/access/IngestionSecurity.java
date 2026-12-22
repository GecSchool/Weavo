package com.weavo.ingestion.access;

import com.weavo.http.WebApiSecurity;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import tools.jackson.databind.ObjectMapper;

/** 내부 조회는 Control의 서비스 토큰만 허용한다. 토큰을 설정하지 않으면 모두 거절한다. */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
public class IngestionSecurity {
  @Bean
  SecurityFilterChain internalApi(
      HttpSecurity http, ObjectMapper json, @Value("${weavo.control.token}") String token)
      throws Exception {
    byte[] expected = ("Bearer " + token).getBytes(StandardCharsets.UTF_8);
    return http.csrf(csrf -> csrf.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(rules ->
            rules
                .requestMatchers("/actuator/health")
                .permitAll()
                .requestMatchers("/internal/**")
                .access((authentication, context) -> {
                  var values = Collections.list(context.getRequest().getHeaders("Authorization"));
                  return new AuthorizationDecision(
                      !token.isBlank()
                          && values.size() == 1
                          && MessageDigest.isEqual(
                              expected, values.getFirst().getBytes(StandardCharsets.UTF_8)));
                })
                .anyRequest()
                .denyAll())
        .exceptionHandling(errors ->
            errors.authenticationEntryPoint((req, res, err) ->
                WebApiSecurity.reject(res, json, 401, "UNAUTHORIZED", "서비스 인증이 필요합니다.")))
        .build();
  }
}
