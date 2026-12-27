package com.weavo.data.record.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.weavo.data.record.infrastructure.SourceMappingClient.SourcesUnavailable;
import com.weavo.testing.HttpStub;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SourceMappingClientTest {
  private static final String PATH = "/internal/v1/project-sources:resolve";
  private final UUID first = UUID.randomUUID(), second = UUID.randomUUID();
  private final UUID shared = UUID.randomUUID(), project = UUID.randomUUID();

  @Test
  void resolvesEveryRequestedSource() throws Exception {
    try (var stub = new HttpStub()) {
      stub.expect("POST", PATH, 200, sources(entry(second, shared), entry(first, shared)));
      assertThat(client(stub).resolve(Set.of(first, second)))
          .isEqualTo(Map.of(first, shared, second, shared));
    }
  }

  @Test
  void rejectsIncompleteOrUnexpectedAnswers() throws Exception {
    var known = entry(first, shared);
    var answers =
        List.of(
            sources(known),
            sources(known, entry(UUID.randomUUID(), shared)),
            sources(known, entry(second, shared), entry(UUID.randomUUID(), shared)),
            sources(known, entry(second, shared), entry(second, UUID.randomUUID())),
            sources(known, "{\"project_source_id\":\"" + second + "\",\"source_id\":null}"),
            sources(known, "null"),
            sources(known, "{\"project_source_id\":\"" + second + "\",\"source_id\":\"x\"}"),
            "{}",
            "not json");
    try (var stub = new HttpStub()) {
      for (var answer : answers) {
        stub.expect("POST", PATH, 200, answer);
        assertUnavailable(client(stub));
      }
      for (int status : new int[] {400, 401, 403, 404, 500, 503}) {
        stub.expect("POST", PATH, status, "{}");
        assertUnavailable(client(stub));
      }
    }
  }

  @Test
  void readsProjectMappingsWithRevision() throws Exception {
    try (var stub = new HttpStub()) {
      stub.expect("GET", mappingsPath(), 200, mappings(project, "7", entry(first, shared)));
      stub.expect("GET", mappingsPath(), 200, mappings(project, "0"));
      var found = client(stub).mappings(project);
      assertThat(found.revision()).isEqualTo(7);
      assertThat(found.sources()).isEqualTo(Map.of(first, shared));
      assertThat(client(stub).mappings(project).sources()).isEmpty();
    }
  }

  @Test
  void rejectsInvalidProjectMappings() throws Exception {
    var answers =
        List.of(
            mappings(UUID.randomUUID(), "7"),
            mappings(project, "null"),
            mappings(project, "7", entry(first, shared), entry(first, shared)),
            "{\"project_id\":\"" + project + "\",\"mapping_revision\":7}",
            "{}",
            "not json");
    try (var stub = new HttpStub()) {
      for (var answer : answers) {
        stub.expect("GET", mappingsPath(), 200, answer);
        assertThatThrownBy(() -> client(stub).mappings(project))
            .as(answer)
            .isInstanceOf(SourcesUnavailable.class);
      }
      for (int status : new int[] {403, 404, 503}) {
        stub.expect("GET", mappingsPath(), status, "{}");
        assertThatThrownBy(() -> client(stub).mappings(project))
            .isInstanceOf(SourcesUnavailable.class);
      }
    }
  }

  private String mappingsPath() {
    return "/internal/v1/projects/" + project + "/source-mappings";
  }

  private static String mappings(UUID project, String revision, String... entries) {
    return "{\"project_id\":\"%s\",\"mapping_revision\":%s,\"sources\":[%s]}"
        .formatted(project, revision, String.join(",", entries));
  }

  @Test
  void failsWithoutConnectionOrToken() throws Exception {
    URI closed;
    try (var stub = new HttpStub()) {
      closed = stub.origin();
      assertUnavailable(new SourceMappingClient(stub.origin(), " "));
    }
    assertUnavailable(new SourceMappingClient(closed, "test-service"));
  }

  private void assertUnavailable(SourceMappingClient client) {
    assertThatThrownBy(() -> client.resolve(Set.of(first, second)))
        .isInstanceOf(SourcesUnavailable.class);
  }

  private static SourceMappingClient client(HttpStub stub) {
    return new SourceMappingClient(stub.origin(), "test-service");
  }

  private static String sources(String... entries) {
    return "{\"sources\":[" + String.join(",", entries) + "]}";
  }

  private static String entry(UUID projectSource, UUID source) {
    return "{\"project_source_id\":\"" + projectSource + "\",\"source_id\":\"" + source + "\"}";
  }
}
