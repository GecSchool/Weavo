package com.weavo.data.record.infrastructure;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** 프로젝트 출처 ID를 Control이 관리하는 공유 출처 ID로 바꾼다. */
@Component
public class SourceMappingClient {
  /** 일부라도 확인하지 못하면 추정하거나 빼지 않고 전체를 실패로 처리한다. */
  public static final class SourcesUnavailable extends RuntimeException {
    SourcesUnavailable(String message, Throwable cause) {
      super(message, cause);
    }
  }

  private final RestClient client;
  private final String token;

  public SourceMappingClient(
      @Value("${weavo.control.origin}") URI origin, @Value("${weavo.service-token}") String token) {
    var factory =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
    factory.setReadTimeout(Duration.ofSeconds(3));
    client = RestClient.builder().baseUrl(origin.toString()).requestFactory(factory).build();
    this.token = token;
  }

  public Map<UUID, UUID> resolve(Set<UUID> projectSourceIds) {
    if (token.isBlank()) throw new SourcesUnavailable("Service token is missing", null);
    Response response;
    try {
      response =
          client
              .post()
              .uri("/internal/v1/project-sources:resolve")
              .headers(h -> h.setBearerAuth(token))
              .contentType(MediaType.APPLICATION_JSON)
              .body(new Request(projectSourceIds))
              .retrieve()
              .body(Response.class);
    } catch (RestClientException failure) {
      throw new SourcesUnavailable("Control did not resolve the sources", failure);
    }
    var sources = new HashMap<UUID, UUID>();
    if (response != null && response.sources() != null) {
      for (var source : response.sources()) {
        if (source == null
            || source.sourceId() == null
            || sources.put(source.projectSourceId(), source.sourceId()) != null)
          throw new SourcesUnavailable("Control returned an invalid source mapping", null);
      }
    }
    if (!sources.keySet().equals(projectSourceIds))
      throw new SourcesUnavailable("Control returned different sources", null);
    return sources;
  }

  private record Request(@JsonProperty("project_source_ids") Set<UUID> projectSourceIds) {}

  private record Response(List<Source> sources) {}

  private record Source(
      @JsonProperty("project_source_id") UUID projectSourceId,
      @JsonProperty("source_id") UUID sourceId) {}
}
