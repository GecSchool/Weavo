package com.weavo.control.access;

import com.weavo.http.WebApiSecurity;
import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class ControlSecurity {
  @Bean
  AccountAccess accountAccess(
      @Value("${weavo.auth.origin}") URI origin,
      @Value("${weavo.service-token}") String token,
      StringRedisTemplate redis) {
    return new AccountAccess(new AccountAccessClient(origin, token), redis);
  }

  @Bean
  @Order(1)
  SecurityFilterChain dataAccess(
      HttpSecurity http, ObjectMapper mapper, @Value("${weavo.data.token}") String token)
      throws Exception {
    var paths =
        org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher
            .withDefaults();
    var get = org.springframework.http.HttpMethod.GET;
    return WebApiSecurity.internal(
        http,
        mapper,
        new org.springframework.security.web.util.matcher.OrRequestMatcher(
            paths.matcher(get, "/internal/v1/projects/{p}/access"),
            paths.matcher(get, "/internal/v1/projects/{p}/source-mappings"),
            paths.matcher(
                org.springframework.http.HttpMethod.POST, "/internal/v1/project-sources:resolve")),
        token);
  }

  @Bean
  @Order(2)
  SecurityFilterChain accountDeletions(
      HttpSecurity http,
      ObjectMapper mapper,
      @Value("${weavo.auth.token:${weavo.service-token}}") String token)
      throws Exception {
    var path =
        org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher
            .withDefaults()
            .matcher(org.springframework.http.HttpMethod.POST, "/internal/v1/account-deletions");
    return WebApiSecurity.internal(http, mapper, path, token);
  }

  @Bean
  SecurityFilterChain controlApi(HttpSecurity http, ObjectMapper mapper, AccountAccess accounts)
      throws Exception {
    http.addFilterAfter(new AccountStatusFilter(accounts, mapper), AuthorizationFilter.class);
    return WebApiSecurity.webApi(http, mapper);
  }
}
