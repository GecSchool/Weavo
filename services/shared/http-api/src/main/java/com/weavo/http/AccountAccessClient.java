package com.weavo.http;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.URI;
import java.time.Duration;
import java.util.UUID;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

final class AccountAccessClient {
  enum Access {
    ACTIVE,
    BLOCKED,
    UNAVAILABLE
  }

  private final RestClient client;
  private final String token;

  AccountAccessClient(URI origin, String token) {
    var factory =
        new JdkClientHttpRequestFactory(
            java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
    factory.setReadTimeout(Duration.ofSeconds(3));
    this.client = RestClient.builder().baseUrl(origin.toString()).requestFactory(factory).build();
    this.token = token;
  }

  Access lookup(UUID userId) {
    if (token.isBlank()) return Access.UNAVAILABLE;
    try {
      var response =
          client
              .get()
              .uri("/internal/v1/accounts/{id}/access-status", userId)
              .headers(headers -> headers.setBearerAuth(token))
              .retrieve()
              .toEntity(Account.class);
      if (response.getStatusCode().value() != 200) return Access.UNAVAILABLE;
      var result = response.getBody();
      if (result == null || !userId.equals(result.id()) || result.status() == null) {
        return Access.UNAVAILABLE;
      }
      return switch (result.status()) {
        case "ACTIVE" -> Access.ACTIVE;
        case "DELETED", "WITHDRAWING" -> Access.BLOCKED;
        default -> Access.UNAVAILABLE;
      };
    } catch (RestClientException failure) {
      return Access.UNAVAILABLE;
    }
  }

  private record Account(
      @JsonProperty("user_id") UUID id, @JsonProperty("access_status") String status) {}
}
