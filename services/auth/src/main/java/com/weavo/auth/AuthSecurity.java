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
  CorsConfiguration sessionCors(@Value("${weavo.auth.allowed-origins}") List<String> origins) {
    var cors = new CorsConfiguration();
    cors.setAllowedOrigins(origins);
    cors.setAllowCredentials(true);
    cors.validateAllowCredentials();
    cors.setAllowedMethods(List.of("POST"));
    cors.setAllowedHeaders(List.of("Content-Type"));
    return cors;
  }

  @Bean
  SecurityFilterChain authEndpoints(HttpSecurity http, CorsConfiguration sessionCors)
      throws Exception {
    var paths = PathPatternRequestMatcher.withDefaults();
    var issue = paths.matcher(HttpMethod.POST, "/auth/v1/email-verifications");
    var confirm = paths.matcher(HttpMethod.POST, "/auth/v1/email-verifications/confirm");
    var signup = paths.matcher(HttpMethod.POST, "/auth/v1/signup");
    var login = paths.matcher(HttpMethod.POST, "/auth/v1/login");
    var restore = paths.matcher(HttpMethod.GET, "/auth/v1/csrf");
    var refresh = paths.matcher(HttpMethod.POST, "/auth/v1/refresh");
    var logout = paths.matcher(HttpMethod.POST, "/auth/v1/logout");
    var restoreCors = new CorsConfiguration(sessionCors);
    restoreCors.setAllowedMethods(List.of("GET"));
    var sessionWriteCors = new CorsConfiguration(sessionCors);
    sessionWriteCors.setAllowedHeaders(List.of("Content-Type", "X-CSRF-Token"));
    var cors = new UrlBasedCorsConfigurationSource();
    cors.registerCorsConfiguration("/auth/v1/login", sessionCors);
    cors.registerCorsConfiguration("/auth/v1/csrf", restoreCors);
    cors.registerCorsConfiguration("/auth/v1/refresh", sessionWriteCors);
    cors.registerCorsConfiguration("/auth/v1/logout", sessionWriteCors);
    return http.cors(config -> config.configurationSource(cors))
        // refresh와 logout은 refresh 쿠키에 결합된 CSRF 값을 검증한다.
        .csrf(csrf -> csrf.ignoringRequestMatchers(issue, confirm, signup, login, refresh, logout))
        .authorizeHttpRequests(rules ->
            rules
                .requestMatchers(issue, confirm, signup, login, restore, refresh, logout)
                .permitAll()
                .requestMatchers("/actuator/health", "/auth/v1/jwks")
                .permitAll()
                .anyRequest()
                .denyAll())
        .build();
  }
}
