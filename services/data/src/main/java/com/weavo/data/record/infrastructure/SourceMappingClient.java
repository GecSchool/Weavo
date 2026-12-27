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
    public SourcesUnavailable(String message) {
      this(message, null);
    }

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
    if (token.isBlank()) throw new SourcesUnavailable("Service token is missing");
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
    var sources = byProjectSource(response == null ? null : response.sources());
    if (!sources.keySet().equals(projectSourceIds))
      throw new SourcesUnavailable("Control returned different sources");
    return sources;
  }

  /** 프로젝트에 승인된 모든 출처와 그 시점의 revision을 조회한다. */
  public Mappings mappings(UUID projectId) {
    if (token.isBlank()) throw new SourcesUnavailable("Service token is missing");
    MappingsResponse response;
    try {
      response =
          client
              .get()
              .uri("/internal/v1/projects/{project}/source-mappings", projectId)
              .headers(h -> h.setBearerAuth(token))
              .retrieve()
              .body(MappingsResponse.class);
    } catch (RestClientException failure) {
      throw new SourcesUnavailable("Control did not return the source mappings", failure);
    }
    if (response == null || !projectId.equals(response.projectId()) || response.revision() == null)
      throw new SourcesUnavailable("Control returned an invalid source mapping");
    return new Mappings(response.revision(), byProjectSource(response.sources()));
  }

  private static Map<UUID, UUID> byProjectSource(List<Source> sources) {
    var result = new HashMap<UUID, UUID>();
    if (sources != null) {
      for (var source : sources) {
        if (source != null
            && source.projectSourceId() != null
            && source.sourceId() != null
            && result.put(source.projectSourceId(), source.sourceId()) == null) continue;
        throw new SourcesUnavailable("Control returned an invalid source mapping");
      }
      return result;
    }
    throw new SourcesUnavailable("Control returned an invalid source mapping");
  }

  /** sources는 project_source_id별 source_id다. */
  public record Mappings(long revision, Map<UUID, UUID> sources) {}

  private record MappingsResponse(
      @JsonProperty("project_id") UUID projectId,
      @JsonProperty("mapping_revision") Long revision,
      List<Source> sources) {}

  private record Request(@JsonProperty("project_source_ids") Set<UUID> projectSourceIds) {}

  private record Response(List<Source> sources) {}

  private record Source(
      @JsonProperty("project_source_id") UUID projectSourceId,
      @JsonProperty("source_id") UUID sourceId) {}
}
