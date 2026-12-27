package com.weavo.control.collection.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.sun.net.httpserver.HttpServer;
import com.weavo.control.collection.domain.LatestRecordCoverage.Target;
import com.weavo.testing.HttpStub;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class CollectionInputsTest {
  private static final String SCHEMAS = "/internal/v1/project-schemas:query";
  private static final String LATEST = "/internal/v1/project-sources/latest-records:query";
  private final JsonMapper json = JsonMapper.shared();
  private final UUID project = UUID.randomUUID();
  private final UUID source = UUID.randomUUID();
  private final String field = UUID.randomUUID().toString();
  private final String token = UUID.randomUUID().toString();
  private final Target a = new Target(project, UUID.randomUUID());
  private final Target b = new Target(project, UUID.randomUUID());
  private final String preparedPath = "/internal/v1/projects/" + project + "/schemas/1/prepared";

  @Test
  void publishedV1RequiresTheApprovedFieldsButNoRecommendationOrLatestRows() throws IOException {
    var approved = (ObjectNode) schemas().at("/projects/0/schema");
    var first = (ObjectNode) approved.at("/fields/0");
    first.put("recommendation_reason", "검증된 필드");
    for (int version : List.of(1, 2)) {
      var response = schemas();
      ((ObjectNode) response.at("/projects/0")).put("schema_version", version);
      try (var stub = new HttpStub()) {
        stub.expect("POST", SCHEMAS, 200, response.toString());
        assertThat(
                new CollectionInputs(stub.origin(), token, json)
                    .matchesPublishedV1(project, approved))
            .isEqualTo(version == 1);
      }
    }
    assertThat(first.has("recommendation_reason")).isTrue();
    first.put("api_name", "renamed");
    try (var stub = new HttpStub()) {
      stub.expect("POST", SCHEMAS, 200, schemas().toString());
      assertThat(
              new CollectionInputs(stub.origin(), token, json)
                  .matchesPublishedV1(project, approved))
          .isFalse();
    }
  }

  @Test
  void checksPreparedV1WithServiceCredentialsRegardlessOfFieldArrayOrder() throws IOException {
    var schema = (ObjectNode) schemas().at("/projects/0/schema");
    var fields = schema.withArray("fields");
    var second = (ObjectNode) fields.get(0).deepCopy();
    fields.add(
        second
            .put("field_id", UUID.randomUUID().toString())
            .put("api_name", "body")
            .put("display_name", "내용")
            .put("description", "본문")
            .put("display_order", 1));
    var response = prepared(schema);
    var reversed = response.withArray("fields");
    reversed.add(reversed.remove(0));
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    expect(server, preparedPath, null, response);
    server.start();
    try {
      var origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
      assertThat(new CollectionInputs(origin, token, json).matchesPreparedV1(project, schema))
          .isTrue();
    } finally {
      server.stop(0);
    }
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "project",
        "version",
        "empty",
        "duplicate",
        "id",
        "description",
        "missingDescription",
        "order",
        "missingOrder",
        "type",
        "nullable",
        "api",
        "name"
      })
  void rejectsDifferentOrIncompletePreparedDefinitions(String problem) throws IOException {
    var schema = (ObjectNode) schemas().at("/projects/0/schema");
    var response = prepared(schema);
    var fields = response.withArray("fields");
    var item = (ObjectNode) fields.get(0);
    switch (problem) {
      case "project" -> response.put("project_id", UUID.randomUUID().toString());
      case "version" -> response.put("schema_version", 2);
      case "empty" -> fields.removeAll();
      case "duplicate" -> fields.add(item.deepCopy().put("display_order", 1));
      case "id" -> item.put("field_id", UUID.randomUUID().toString());
      case "description" -> item.put("description", "다른 설명");
      case "missingDescription" -> item.remove("description");
      case "order" -> item.put("display_order", 1);
      case "missingOrder" -> item.remove("display_order");
      case "type" -> item.put("type", "number");
      case "nullable" -> item.put("nullable", false);
      case "api" -> item.put("api_name", "body");
      case "name" -> item.put("display_name", "본문");
    }
    try (var stub = new HttpStub()) {
      stub.expect("GET", preparedPath, 200, response.toString());
      var client = new CollectionInputs(stub.origin(), token, json);
      assertThat(client.matchesPreparedV1(project, schema)).isFalse();
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {404, 503})
  void unavailablePreparedDefinitionIsNotAConfirmedMismatch(int status) throws IOException {
    try (var stub = new HttpStub()) {
      stub.expect("GET", preparedPath, status, "invalid-private-body");
      var client = new CollectionInputs(stub.origin(), token, json);
      var failure =
          catchThrowable(
              () -> client.matchesPreparedV1(project, schemas().at("/projects/0/schema")));
      assertThat(failure)
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("Ingestion query returned " + status);
    }
  }

  private ObjectNode prepared(ObjectNode schema) {
    return schema.deepCopy().put("project_id", project.toString()).put("schema_version", 1);
  }

  @Test
  void authenticatesBothQueriesAndMatchesReorderedLinksWithinOneProject() throws IOException {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    var schemaRequest = json.createObjectNode();
    schemaRequest.putArray("project_ids").add(project.toString());
    var latestRequest = json.createObjectNode().put("source_id", source.toString());
    var targets = latestRequest.putArray("targets");
    for (var target : List.of(a, b))
      targets
          .addObject()
          .put("project_id", project.toString())
          .put("project_source_id", target.projectSourceId().toString());
    var latest = latest();
    var rows = latest.withArray("projects");
    var first = rows.get(0);
    rows.addObject()
        .put("project_id", project.toString())
        .put("project_source_id", b.projectSourceId().toString())
        .put("schema_version", 1)
        .put("dataset_revision", 2)
        .putArray("latest_records")
        .addObject()
        .putObject("field_values")
        .put(field, "new");
    rows.add(rows.remove(0));
    expect(server, SCHEMAS, schemaRequest, schemas());
    expect(server, LATEST, latestRequest, latest);
    server.start();
    try {
      var origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
      var inputs = new CollectionInputs(origin, token, json).load(source, List.of(a, b));
      assertThat(inputs.keySet())
          .containsExactlyInAnyOrder(a.projectSourceId(), b.projectSourceId());
      var full = inputs.get(a.projectSourceId());
      assertThat(full.version()).isOne();
      assertThat(full.schema()).isEqualTo(schemas().at("/projects/0/schema"));
      assertThat(full.latest()).isEqualTo(first.get("latest_records"));
      assertThat(
              inputs.get(b.projectSourceId()).latest().at("/0/field_values/" + field).stringValue())
          .isEqualTo("new");
    } finally {
      server.stop(0);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"missing", "duplicate", "private", "version", "fields"})
  void neverRequestsLatestValuesWithoutValidPublicSchemas(String problem) throws IOException {
    var data = schemas();
    var rows = data.withArray("projects");
    var row = (ObjectNode) rows.get(0);
    switch (problem) {
      case "missing" -> rows.removeAll();
      case "duplicate" -> rows.add(row.deepCopy());
      case "private" -> row.put("is_public", false);
      case "version" -> row.put("schema_version", 0);
      case "fields" -> row.putObject("schema").putArray("fields");
    }
    try (var stub = new HttpStub()) {
      stub.expect("POST", SCHEMAS, 200, data.toString());
      rejects(stub);
    }
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"missing", "duplicate", "source", "target", "version", "null", "four", "field"})
  void refusesIncompleteOrIncompatibleLatestRecords(String problem) throws IOException {
    var data = latest();
    var rows = data.withArray("projects");
    var row = (ObjectNode) rows.get(0);
    switch (problem) {
      case "missing" -> rows.removeAll();
      case "duplicate" -> rows.add(row.deepCopy());
      case "source" -> data.put("source_id", UUID.randomUUID().toString());
      case "target" -> row.put("project_source_id", b.projectSourceId().toString());
      case "version" -> row.put("schema_version", 2);
      case "null" -> row.putNull("latest_records");
      case "four" -> {
        for (int i = 0; i < 4; i++)
          row.withArray("latest_records").addObject().putObject("field_values").put(field, "value");
      }
      case "field" -> row.withArray("latest_records").addObject().putObject("field_values");
    }
    try (var stub = new HttpStub()) {
      stub.expect("POST", SCHEMAS, 200, schemas().toString());
      stub.expect("POST", LATEST, 200, data.toString());
      rejects(stub);
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {200, 302, 409, 503})
  void invalidOrUnavailableResponsesNeverBecomeEmptyRecords(int status) throws IOException {
    try (var stub = new HttpStub()) {
      stub.expect("POST", SCHEMAS, 200, schemas().toString());
      stub.expect("POST", LATEST, status, "invalid-private-body");
      rejects(stub);
    }
  }

  private void rejects(HttpStub stub) {
    var client = new CollectionInputs(stub.origin(), token, json);
    var failure = catchThrowable(() -> client.load(source, List.of(a)));
    assertThat(failure).isInstanceOf(RuntimeException.class);
    for (var cause = failure; cause != null; cause = cause.getCause()) {
      var message = String.valueOf(cause.getMessage());
      assertThat(message.contains("invalid-private-body") || message.contains(token)).isFalse();
    }
  }

  private ObjectNode schemas() {
    var response = json.createObjectNode();
    response
        .putArray("projects")
        .addObject()
        .put("project_id", project.toString())
        .put("is_public", true)
        .put("schema_version", 1)
        .put("schema_metadata_revision", 0)
        .putObject("schema")
        .putArray("fields")
        .addObject()
        .put("field_id", field)
        .put("api_name", "title")
        .put("display_name", "제목")
        .putNull("description")
        .put("display_order", 0)
        .put("type", "string")
        .put("nullable", true);
    return response;
  }

  private ObjectNode latest() {
    var response = json.createObjectNode().put("source_id", source.toString());
    response
        .putArray("projects")
        .addObject()
        .put("project_id", project.toString())
        .put("project_source_id", a.projectSourceId().toString())
        .put("schema_version", 1)
        .put("dataset_revision", 2)
        .putArray("latest_records");
    return response;
  }

  private void expect(HttpServer server, String path, JsonNode request, JsonNode response) {
    server.createContext(
        path,
        exchange -> {
          try (exchange) {
            if (!(request == null ? "GET" : "POST").equals(exchange.getRequestMethod())
                || !("Bearer " + token)
                    .equals(exchange.getRequestHeaders().getFirst("Authorization"))
                || (request != null && !request.equals(json.readTree(exchange.getRequestBody())))) {
              exchange.sendResponseHeaders(400, -1);
              return;
            }
            var bytes = response.toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
          }
        });
  }
}
