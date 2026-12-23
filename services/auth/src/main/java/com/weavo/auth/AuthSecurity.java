package com.weavo.auth;

import com.weavo.http.WebApiSecurity;
import java.util.List;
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
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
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
  CorsConfiguration loginCors(@Value("${weavo.auth.allowed-origins}") List<String> origins) {
    var cors = new CorsConfiguration();
    cors.setAllowedOrigins(origins);
    cors.setAllowCredentials(true);
    cors.validateAllowCredentials();
    cors.setAllowedMethods(List.of("POST"));
    cors.setAllowedHeaders(List.of("Content-Type"));
    return cors;
  }

  @Bean
  SecurityFilterChain authEndpoints(HttpSecurity http, CorsConfiguration loginCors)
      throws Exception {
    var paths = PathPatternRequestMatcher.withDefaults();
    var issue = paths.matcher(HttpMethod.POST, "/auth/v1/email-verifications");
    var confirm = paths.matcher(HttpMethod.POST, "/auth/v1/email-verifications/confirm");
    var signup = paths.matcher(HttpMethod.POST, "/auth/v1/signup");
    var login = paths.matcher(HttpMethod.POST, "/auth/v1/login");
    var cors = new UrlBasedCorsConfigurationSource();
    cors.registerCorsConfiguration("/auth/v1/login", loginCors);
    return http.cors(config -> config.configurationSource(cors))
        .csrf(csrf -> csrf.ignoringRequestMatchers(issue, confirm, signup, login))
        .authorizeHttpRequests(rules ->
            rules
                .requestMatchers(issue, confirm, signup, login)
                .permitAll()
                .requestMatchers("/actuator/health", "/auth/v1/jwks")
                .permitAll()
                .anyRequest()
                .denyAll())
        .build();
  }
}
