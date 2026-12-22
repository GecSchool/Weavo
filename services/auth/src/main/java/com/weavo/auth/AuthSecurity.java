package com.weavo.auth;

import com.weavo.http.WebApiSecurity;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
public class AuthSecurity {
  @Bean
  PasswordEncoder passwordEncoder() {
    String id = "pbkdf2-sha256-v1";
    var encoder =
        new Pbkdf2PasswordEncoder(
            "", 16, 600_000, Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256);
    return new DelegatingPasswordEncoder(id, Map.of(id, encoder));
  }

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
    var signup = paths.matcher(HttpMethod.POST, "/auth/v1/signup");
    return http.csrf(csrf -> csrf.ignoringRequestMatchers(issue, confirm, signup))
        .authorizeHttpRequests(rules ->
            rules
                .requestMatchers(issue, confirm, signup)
                .permitAll()
                .requestMatchers("/actuator/health", "/auth/v1/jwks")
                .permitAll()
                .anyRequest()
                .denyAll())
        .build();
  }
}
