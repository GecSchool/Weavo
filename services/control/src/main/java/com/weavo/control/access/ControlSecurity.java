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
    return WebApiSecurity.internalRead(http, mapper, "/internal/v1/projects/{p}/access", token);
  }

  @Bean
  SecurityFilterChain controlApi(HttpSecurity http, ObjectMapper mapper, AccountAccess accounts)
      throws Exception {
    http.addFilterAfter(new AccountStatusFilter(accounts, mapper), AuthorizationFilter.class);
    return WebApiSecurity.webApi(http, mapper);
  }
}
