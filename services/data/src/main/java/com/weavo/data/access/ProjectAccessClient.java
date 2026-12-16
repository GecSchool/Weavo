package com.weavo.data.access;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

final class ProjectAccessClient {
  enum Result {
    ALLOWED,
    DENIED,
    UNAVAILABLE
  }

  enum Scope {
    READ,
    MANAGE
  }

  private final RestClient client;
  private final String token;

  ProjectAccessClient(URI origin, String token) {
    var factory =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
    factory.setReadTimeout(Duration.ofSeconds(3));
    client = RestClient.builder().baseUrl(origin.toString()).requestFactory(factory).build();
    this.token = token;
  }

  Result forKey(UUID project, UUID keyId) {
    return check(project, "API_KEY", keyId, Scope.READ);
  }

  Result forUser(UUID project, UUID userId, Scope scope) {
    return check(project, "USER", userId, scope);
  }

  private Result check(UUID project, String type, UUID principal, Scope scope) {
    if (token.isBlank()) return Result.UNAVAILABLE;
    try {
      var response =
          client
              .get()
              .uri("/internal/v1/projects/{project}/access", project)
              .headers(h -> h.setBearerAuth(token))
              .header("X-Principal-Type", type)
              .header("X-Principal-Id", principal.toString())
              .header("X-Access-Scope", scope.name())
              .retrieve()
              .toEntity(Decision.class);
      var decision = response.getBody();
      if (response.getStatusCode().value() != 200
          || decision == null
          || !project.equals(decision.projectId())
          || !Boolean.TRUE.equals(decision.allowed())) return Result.UNAVAILABLE;
      return Result.ALLOWED;
    } catch (HttpClientErrorException.Forbidden denied) {
      return Result.DENIED;
    } catch (RestClientException unavailable) {
      return Result.UNAVAILABLE;
    }
  }

  private record Decision(@JsonProperty("project_id") UUID projectId, Boolean allowed) {}
}
