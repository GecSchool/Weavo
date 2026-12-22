package com.weavo.auth;

import com.weavo.http.WebApiSecurity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
public class AuthSecurity {
  @Bean
  @Order(1)
  SecurityFilterChain controlAccess(
      HttpSecurity http, ObjectMapper mapper, @Value("${weavo.control.token}") String token)
      throws Exception {
    return WebApiSecurity.internalRead(
        http, mapper, "/internal/v1/accounts/{userId}/access-status", token);
  }

  @Bean
  SecurityFilterChain authEndpoints(HttpSecurity http) throws Exception {
    var paths = PathPatternRequestMatcher.withDefaults();
    var issue = paths.matcher(HttpMethod.POST, "/auth/v1/email-verifications");
    var confirm = paths.matcher(HttpMethod.POST, "/auth/v1/email-verifications/confirm");
    return http.csrf(csrf -> csrf.ignoringRequestMatchers(issue, confirm))
        .authorizeHttpRequests(rules ->
            rules
                .requestMatchers(issue, confirm)
                .permitAll()
                .requestMatchers("/actuator/health", "/auth/v1/jwks")
                .permitAll()
                .anyRequest()
                .denyAll())
        .build();
  }
}
