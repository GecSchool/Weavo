package com.weavo.control.access;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

final class AccountAccessClient {

  private final RestClient client;
  private final String token;

  AccountAccessClient(URI origin, String token) {
    var factory =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
    factory.setReadTimeout(Duration.ofSeconds(3));
    this.client = RestClient.builder().baseUrl(origin.toString()).requestFactory(factory).build();
    this.token = token;
  }

  AccountAccess.Status lookup(UUID userId) {
    if (token.isBlank()) return AccountAccess.Status.UNAVAILABLE;
    try {
      var response =
          client
              .get()
              .uri("/internal/v1/accounts/{id}/access-status", userId)
              .headers(headers -> headers.setBearerAuth(token))
              .retrieve()
              .toEntity(Account.class);
      if (response.getStatusCode().value() != 200) return AccountAccess.Status.UNAVAILABLE;
      var result = response.getBody();
      if (result == null || !userId.equals(result.id()) || result.status() == null) {
        return AccountAccess.Status.UNAVAILABLE;
      }
      return switch (result.status()) {
        case "ACTIVE" -> AccountAccess.Status.ACTIVE;
        case "DELETED", "WITHDRAWING" -> AccountAccess.Status.BLOCKED;
        default -> AccountAccess.Status.UNAVAILABLE;
      };
    } catch (RestClientException failure) {
      return AccountAccess.Status.UNAVAILABLE;
    }
  }

  private record Account(
      @JsonProperty("user_id") UUID id, @JsonProperty("access_status") String status) {}
}
