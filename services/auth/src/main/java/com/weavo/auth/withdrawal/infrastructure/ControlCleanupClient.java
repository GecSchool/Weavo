package com.weavo.auth.withdrawal.infrastructure;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class ControlCleanupClient {
  private static final Pattern JOB_ID =
      Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");

  private final RestClient client;
  private final URI origin;
  private final String token;

  public ControlCleanupClient(
      @Value("${weavo.control.origin}") URI origin, @Value("${weavo.service-token}") String token) {
    var factory =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
    factory.setReadTimeout(Duration.ofSeconds(3));
    this.client = RestClient.builder().requestFactory(factory).build();
    this.origin = origin;
    this.token = token;
  }

  public void requireConfigured() {
    if (token == null
        || token.isBlank()
        || token.chars().anyMatch(c -> c <= 32 || c > 126)
        || origin == null
        || origin.getHost() == null
        || !("http".equalsIgnoreCase(origin.getScheme())
            || "https".equalsIgnoreCase(origin.getScheme()))
        || origin.getPort() == 0
        || origin.getPort() > 65535
        || origin.getUserInfo() != null
        || origin.getQuery() != null
        || origin.getFragment() != null
        || !(origin.getRawPath().isEmpty() || "/".equals(origin.getRawPath()))) {
      throw new Unavailable();
    }
  }

  public UUID request(UUID ownerId) {
    requireConfigured();
    try {
      return client
          .post()
          .uri(origin.resolve("/internal/v1/account-deletions"))
          .headers(headers -> headers.setBearerAuth(token))
          .contentType(MediaType.APPLICATION_JSON)
          .body(Map.of("owner_id", ownerId))
          .exchange((request, response) -> {
            var status = response.getStatusCode();
            // 타임아웃은 접수 거절의 근거가 되지 않는다.
            if (status.is4xxClientError() && status.value() != 408) throw new Rejected();
            if (status.value() != 202) throw new Unavailable();
            var receipt = response.bodyTo(Receipt.class);
            if (receipt == null
                || !"ACCEPTED".equals(receipt.status())
                || receipt.jobId() == null
                || !JOB_ID.matcher(receipt.jobId()).matches()) {
              throw new Unavailable();
            }
            return UUID.fromString(receipt.jobId());
          });
    } catch (ResourceAccessException failure) {
      throw new Unavailable(failure);
    } catch (RestClientException malformed) {
      // 역직렬화 예외에는 응답 본문 일부가 포함될 수 있다.
      throw new Unavailable();
    }
  }

  private record Receipt(@JsonProperty("job_id") String jobId, String status) {}

  public static final class Rejected extends RuntimeException {}

  public static final class Unavailable extends RuntimeException {
    public Unavailable() {}

    private Unavailable(Throwable cause) {
      super(cause);
    }
  }
}
