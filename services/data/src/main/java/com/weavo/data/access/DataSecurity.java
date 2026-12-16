package com.weavo.data.access;

import com.weavo.http.WebApiSecurity;
import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
public class DataSecurity {
  @Bean
  ProjectAccessClient projectAccessClient(
      @Value("${weavo.control.origin}") URI origin, @Value("${weavo.service-token}") String token) {
    return new ProjectAccessClient(origin, token);
  }

  @Bean
  SecurityFilterChain dataApi(
      HttpSecurity http,
      ObjectMapper mapper,
      ProjectKeys keys,
      KeyUsage usage,
      ProjectAccessClient control)
      throws Exception {
    http.addFilterBefore(
        new DataAccessFilter(mapper, keys, usage, control), AuthorizationFilter.class);
    return WebApiSecurity.webApi(http, mapper);
  }
}
