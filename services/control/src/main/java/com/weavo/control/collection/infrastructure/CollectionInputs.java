package com.weavo.control.collection.infrastructure;

import static com.weavo.worker.infrastructure.messaging.MessageValidation.*;

import com.weavo.control.collection.domain.LatestRecordCoverage;
import com.weavo.control.collection.domain.LatestRecordCoverage.Target;
import com.weavo.worker.infrastructure.messaging.ContractViolationException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 최초 수집의 준비 정의와 반복 수집의 공개 정의·최신값을 조회한다. */
@Service
public class CollectionInputs {
  public record Input(int version, JsonNode schema, JsonNode latest) {}

  private final URI origin;
  private final String token;
  private final ObjectMapper json;
  private final RestClient client;

  public CollectionInputs(
      @Value("${weavo.ingestion.origin:${WEAVO_INGESTION_ORIGIN:http://localhost:8084}}")
          URI origin,
      @Value("${weavo.service-token}") String token,
      ObjectMapper json) {
    this.origin = origin;
    this.token = token;
    this.json = json;
    var factory =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
    factory.setReadTimeout(Duration.ofSeconds(3));
    client = RestClient.builder().requestFactory(factory).build();
  }

  /** 준비 정의만 대조한다. 현재 변경의 성공 여부는 schema.prepared로 확인해야 한다. */
  public boolean matchesPreparedV1(UUID project, JsonNode schema) {
    var prepared = query("/internal/v1/projects/" + project + "/schemas/1/prepared", null);
    var version = prepared.path("schema_version");
    if (!project.toString().equals(prepared.path("project_id").asString(""))
        || !version.isIntegralNumber()
        || !version.canConvertToInt()
        || version.intValue() != 1) return false;
    try {
      return fields(schema).equals(fields(prepared));
    } catch (ContractViolationException malformed) {
      return false;
    }
  }

  /** 이미 공개된 다른 출처를 유지한 채 동일 v1에 연결 하나를 추가할 수 있는지 확인한다. */
  public boolean matchesPublishedV1(UUID project, JsonNode definition) {
    var row = published(List.of(project)).get(project);
    if (row.get("schema_version").intValue() != 1) return false;
    var schema = definition.deepCopy();
    for (var field : schema.path("fields")) {
      if (!(field instanceof tools.jackson.databind.node.ObjectNode value)) return false;
      value.remove("recommendation_reason");
    }
    return fields(schema).equals(fields(row.get("schema")));
  }

  private static Map<String, JsonNode> fields(JsonNode definition) {
    schema(definition, "$", false);
    var fields = new HashMap<String, JsonNode>();
    var orders = new HashSet<Integer>();
    for (var field : definition.get("fields")) {
      if (!field.has("description")
          || !field.hasNonNull("display_order")
          || !orders.add(field.get("display_order").intValue())
          || fields.put(field.get("field_id").stringValue(), field) != null) invalid("$.fields");
    }
    if (fields.isEmpty()) invalid("$.fields");
    return fields;
  }

  public Map<UUID, Input> load(UUID source, List<Target> targets) {
    var links = new HashSet<UUID>();
    if (targets.isEmpty() || targets.stream().anyMatch(t -> !links.add(t.projectSourceId())))
      throw new IllegalArgumentException("Expected distinct collection targets");
    var projects = targets.stream().map(Target::projectId).distinct().toList();
    var schemas = published(projects);
    var request = json.createObjectNode().put("source_id", source.toString());
    var requested = request.putArray("targets");
    for (var target : targets) {
      requested
          .addObject()
          .put("project_id", target.projectId().toString())
          .put("project_source_id", target.projectSourceId().toString());
    }
    var result = query("/internal/v1/project-sources/latest-records:query", request);
    var inputs = new HashMap<UUID, Input>();
    var returned = new ArrayList<Target>();
    for (var row : array(result.get("projects"), "$.projects")) {
      var project = id(row, "project_id");
      var link = id(row, "project_source_id");
      var published = schemas.get(project);
      positiveInt(row.get("schema_version"), "$.projects.schema_version");
      nonnegative(row.get("dataset_revision"), "$.projects.dataset_revision", false);
      if (published == null || !published.get("schema_version").equals(row.get("schema_version")))
        invalid("$.projects.schema_version");
      var schema = published.get("schema");
      var records = row.get("latest_records");
      latestRecords(records, schema, "$.projects.latest_records");
      for (var record : records) {
        if (record.get("field_values").size() != schema.get("fields").size())
          invalid("$.projects.latest_records.field_values");
      }
      returned.add(new Target(project, link));
      inputs.put(link, new Input(row.get("schema_version").intValue(), schema, records));
    }
    LatestRecordCoverage.verify(source, targets, id(result, "source_id"), returned);
    return Map.copyOf(inputs);
  }

  public long deletionCount(UUID project, UUID link) {
    var row =
        query(
            "/internal/source-data/deletion-preview",
            Map.of("project_id", project, "project_source_id", link));
    if (!project.equals(id(row, "project_id")) || !link.equals(id(row, "project_source_id")))
      invalid("$.project_source_id");
    var count = row.path("record_count");
    if (!count.isIntegralNumber() || !count.canConvertToLong() || count.longValue() < 0)
      invalid("$.record_count");
    return count.longValue();
  }

  public static final class NoPublishedSchema extends IllegalStateException {}

  public JsonNode preparedV1(UUID project) {
    var body = query("/internal/v1/projects/" + project + "/schemas/1/prepared", null);
    if (!project.equals(id(body, "project_id")) || body.path("schema_version").asInt() != 1)
      invalid("$.schema_version");
    var definition = json.createObjectNode().set("fields", body.get("fields"));
    fields(definition);
    var result = json.createObjectNode().put("schema_version", 1).put("is_public", false);
    result.set("schema", definition);
    return result;
  }

  public JsonNode publishedSchema(UUID project) {
    return published(List.of(project)).get(project);
  }

  private Map<UUID, JsonNode> published(List<UUID> projects) {
    var response = query("/internal/v1/project-schemas:query", Map.of("project_ids", projects));
    var rows = new HashMap<UUID, JsonNode>();
    for (var row : array(response.get("projects"), "$.projects")) {
      if (rows.put(id(row, "project_id"), row) != null) invalid("$.projects.project_id");
      if (!row.path("is_public").isBoolean()) invalid("$.projects.is_public");
      if (!row.get("is_public").booleanValue()) {
        if (projects.size() == 1
            && projects.getFirst().equals(id(row, "project_id"))
            && row.path("schema_version").isNull()
            && row.path("schema").isNull()) throw new NoPublishedSchema();
        invalid("$.projects.is_public");
      }
      positiveInt(row.get("schema_version"), "$.projects.schema_version");
      nonnegative(
          row.get("schema_metadata_revision"), "$.projects.schema_metadata_revision", false);
      var definition = row.get("schema");
      schema(definition, "$.projects.schema", false);
      var fields = definition.get("fields");
      if (fields.isEmpty()) invalid("$.projects.schema.fields");
      var ids = new HashSet<String>();
      for (var field : fields) {
        if (!ids.add(field.get("field_id").stringValue()))
          invalid("$.projects.schema.fields.field_id");
      }
    }
    if (rows.size() != projects.size() || !rows.keySet().containsAll(projects))
      invalid("$.projects");
    return rows;
  }

  private static UUID id(JsonNode row, String name) {
    uuid(row.get(name), "$." + name, false);
    return UUID.fromString(row.get(name).stringValue());
  }

  private JsonNode query(String path, Object request) {
    if (token.isBlank()
        || token.chars().anyMatch(c -> c <= 32 || c > 126)
        || origin.getHost() == null
        || origin.getUserInfo() != null
        || origin.getQuery() != null
        || origin.getFragment() != null
        || !("http".equalsIgnoreCase(origin.getScheme())
            || "https".equalsIgnoreCase(origin.getScheme())))
      throw new IllegalStateException("Ingestion connection is not configured");
    try {
      var uri = origin.resolve(path);
      RestClient.RequestHeadersSpec<?> call =
          request == null
              ? client.get().uri(uri)
              : client
                  .post()
                  .uri(uri)
                  .contentType(MediaType.APPLICATION_JSON)
                  .body(json.writeValueAsBytes(request));
      return call.headers(headers -> headers.setBearerAuth(token))
          .exchange((http, response) -> {
            int status = response.getStatusCode().value();
            if (status != 200)
              throw new IllegalStateException("Ingestion query returned " + status);
            var body =
                json.reader()
                    .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(response.getBody());
            return object(body, "$", false);
          });
    } catch (RestClientException | JacksonException failure) {
      // 응답 본문과 인증 정보는 호출부의 재시도 로그에도 남기지 않는다.
      throw ContractViolationException.fromRedactedCause("Ingestion query failed", failure);
    }
  }
}
