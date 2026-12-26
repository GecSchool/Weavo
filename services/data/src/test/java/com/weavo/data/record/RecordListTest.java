package com.weavo.data.record;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.weavo.data.PeerServices;
import com.zaxxer.hikari.HikariDataSource;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class RecordListTest {
  private static final PeerServices PEERS = startPeers();

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired JdbcClient db;
  @Autowired HikariDataSource pool;
  @LocalServerPort int port;
  private final UUID project = UUID.randomUUID();
  private final UUID projectSource = UUID.randomUUID();
  private final UUID source = UUID.randomUUID();
  private final List<Long> ids = new ArrayList<>();
  private RecordFixture fixture;
  private String[] fields;

  private record Reply(int status, JsonNode body) {}

  @DynamicPropertySource
  static void peers(DynamicPropertyRegistry registry) {
    PEERS.register(registry);
  }

  @AfterAll
  static void stop() {
    PEERS.close();
  }

  /** 레코드 1~5번. 5번은 모든 사용자 필드가 비어 있다. */
  @BeforeEach
  void publish() {
    fixture = new RecordFixture(db);
    fixture.activate(project, 1);
    fixture.schema(project, 1);
    fields =
        new String[] {
          field(0, "title", "string"),
          field(1, "price", "number"),
          field(2, "open", "boolean"),
          field(3, "day", "date"),
          field(4, "at", "datetime"),
          field(5, "link", "url")
        };
    PEERS.mapSource(projectSource, source);
    add(
        "\"100% Notice\"",
        "9", "true", "\"2026-01-09\"", "\"2026-01-01T00:00:00Z\"", "\"https://a.example/\"");
    add(
        "\"100 notice\"",
        "10",
        "false",
        "\"2026-01-10\"",
        "\"2026-01-01T00:00:00.500Z\"",
        "\"https://b.example/\"");
    add("\"a_b\"", "-1.5", "true", "\"2025-12-31\"", "\"2026-01-01T00:00:00.500000001Z\"", "null");
    add("\"\"", "10", "false", "\"2026-01-10\"", "\"2025-12-31T23:59:59Z\"", "null");
    ids.add(fixture.record(project, 1, projectSource, null, "{}", null));
  }

  @Test
  void returnsRecordsInIdOrderWithMeta() throws Exception {
    db.sql("UPDATE project_data_state SET dataset_revision = 7 WHERE project_id = ?")
        .param(project)
        .update();
    fixture.record(project, 1, projectSource, UUID.randomUUID(), "{}", null);
    fixture.schema(project, 2);
    fixture.record(project, 2, projectSource, UUID.randomUUID(), "{}", null);

    var body = ok("");
    assertThat(numbers(body)).containsExactly(1, 2, 3, 4, 5);
    var first = body.at("/data/0");
    assertThat(first.propertyNames())
        .containsExactlyInAnyOrder(
            "record_id",
            "source_id",
            "source_url",
            "collected_at",
            "title",
            "price",
            "open",
            "day",
            "at",
            "link");
    assertThat(first.get("source_id").stringValue()).isEqualTo(source.toString());
    assertThat(first.get("price").intValue()).isEqualTo(9);
    assertThat(body.at("/data/4/title").isNull()).isTrue();
    var meta = body.get("meta");
    assertThat(meta.propertyNames())
        .containsExactlyInAnyOrder(
            "schema_version", "dataset_revision", "returned_count", "next_cursor", "has_more");
    assertThat(meta.get("schema_version").intValue()).isEqualTo(1);
    assertThat(meta.get("dataset_revision").longValue()).isEqualTo(7);
    assertThat(meta.get("returned_count").intValue()).isEqualTo(5);
    assertThat(meta.get("has_more").booleanValue()).isFalse();
    assertThat(meta.get("next_cursor").isNull()).isTrue();
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "title|eq|a_b|3",
        "title|eq|A_B|",
        "title|contains|NOTICE|1 2",
        "title|contains|100%|1",
        "title|contains|_|3",
        "title|contains|\\|",
        "title|is_null|true|5",
        "title|is_null|false|1 2 3 4",
        "price|eq|10.0|2 4",
        "price|gt|9|2 4",
        "price|gte|9|1 2 4",
        "price|lt|9|3",
        "price|lte|1e1|1 2 3 4",
        "price|is_null|true|5",
        "open|eq|true|1 3",
        "open|is_null|true|5",
        "day|gt|2026-01-09|2 4",
        "day|lte|2026-01-09|1 3",
        "at|eq|2026-01-01T09:00:00+09:00|1",
        "at|gt|2026-01-01T00:00:00Z|2 3",
        "at|gte|2026-01-01T00:00:00.5Z|2 3",
        "at|lte|2026-01-01T00:00:00.500Z|1 2 4",
        "link|eq|https://a.example/|1",
        "link|is_null|true|3 4 5",
        "source_url|is_null|true|1 2 3 4 5",
        "collected_at|eq|2026-12-01T12:04:05+09:00|1 2 3 4 5",
        "collected_at|gt|2026-12-01T03:04:05Z|",
        "record_id|is_null|true|"
      })
  void filtersByFieldType(String field, String operator, String value, String expected)
      throws Exception {
    assertThat(numbers(ok("filter[" + field + "][" + operator + "]", value)))
        .containsExactlyElementsOf(parse(expected));
  }

  @Test
  void combinesFiltersWithAnd() throws Exception {
    assertThat(numbers(ok("filter[price][eq]", "10", "filter[title][contains]", "notice")))
        .containsExactly(2);
    var range = new String[] {"filter[price][gt]", "-2", "filter[price][lt]", "10"};
    assertThat(numbers(ok(range))).containsExactly(1, 3);
    var second = Long.toString(ids.get(1));
    assertThat(numbers(ok("filter[record_id][gte]", second, "filter[open][eq]", "false")))
        .containsExactly(2, 4);
    // 같은 조건을 두 번 보내도 하나를 버리지 않는다.
    assertThat(numbers(ok("filter[title][eq]", "a_b", "filter[title][eq]", ""))).isEmpty();
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "record_id|desc|5 4 3 2 1",
        "price|asc|3 1 2 4 5",
        "price|desc|4 2 1 3 5",
        "title|asc|4 2 1 3 5",
        "title|desc|3 1 2 4 5",
        "open|asc|2 4 1 3 5",
        "day|asc|3 1 2 4 5",
        "at|asc|4 1 2 3 5",
        "at|desc|3 2 1 4 5",
        "link|asc|1 2 3 4 5",
        "link|desc|2 1 5 4 3",
        "collected_at|desc|5 4 3 2 1",
        "source_url|asc|1 2 3 4 5"
      })
  void sortsNullsLastAndBreaksTiesInTheSameDirection(String field, String order, String expected)
      throws Exception {
    assertThat(numbers(ok("sort_by", field, "sort_order", order)))
        .containsExactlyElementsOf(parse(expected));
  }

  @Test
  void limitsRowsAndReportsMore() throws Exception {
    var body = ok("limit", "2", "sort_by", "price");
    assertThat(numbers(body)).containsExactly(3, 1);
    assertThat(body.at("/meta/returned_count").intValue()).isEqualTo(2);
    assertThat(body.at("/meta/has_more").booleanValue()).isTrue();
    assertThat(ok("limit", "5").at("/meta/has_more").booleanValue()).isFalse();
    assertThat(numbers(ok("limit", "500"))).hasSize(5);
  }

  @Test
  void usesDefaultLimitOfOneHundred() throws Exception {
    for (int i = 0; i < 96; i++) fixture.record(project, 1, projectSource, null, "{}", null);
    var body = ok("");
    assertThat(body.at("/meta/returned_count").intValue()).isEqualTo(100);
    assertThat(body.at("/meta/has_more").booleanValue()).isTrue();
  }

  @Test
  void selectsFieldsIndependentlyOfFiltersAndSort() throws Exception {
    var body = ok("fields", "day,title", "sort_by", "price", "filter[open][eq]", "true");
    assertThat(numbers(body)).containsExactly(3, 1);
    assertThat(body.at("/data/0").propertyNames())
        .containsExactlyInAnyOrder(
            "record_id", "source_id", "source_url", "collected_at", "day", "title");
    assertThat(body.at("/data/0/day").stringValue()).isEqualTo("2025-12-31");
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "limit|0",
        "limit|501",
        "limit|x",
        "sort_by|missing",
        "sort_order|ASC",
        "fields|missing",
        "fields|record_id",
        "cursor|abc",
        "filter|1",
        "filter[title]|1",
        "filter[title][eq][x]|1",
        "filter[missing][eq]|1",
        "filter[title][gt]|a",
        "filter[title][or]|a",
        "filter[title][is_null]|yes",
        "filter[price][contains]|1",
        "filter[price][eq]|abc",
        "filter[price][eq]|1e999999999",
        "filter[price][eq]|1e-99999",
        "filter[price][eq]|NaN",
        "filter[open][eq]|1",
        "filter[open][gt]|true",
        "filter[day][eq]|2026-02-30",
        "filter[day][eq]|2026-1-1",
        "filter[at][eq]|2026-01-01T00:00:00",
        "filter[link][contains]|a",
        "filter[record_id][eq]|1.5",
        "filter[record_id][eq]|9223372036854775808",
        "filter[record_id][contains]|1",
        "filter[collected_at][eq]|today"
      })
  void rejectsInvalidQueries(String name, String value) throws Exception {
    var reply = call(1, name, value);
    assertThat(reply.status()).as(reply.body().toString()).isEqualTo(400);
    assertThat(reply.body().at("/error/code").stringValue()).isEqualTo("INVALID_REQUEST");
  }

  @Test
  void bindsValuesInsteadOfRunningThem() throws Exception {
    assertThat(numbers(ok("filter[title][eq]", "' OR '1'='1"))).isEmpty();
    assertThat(call(1, "sort_by", "title; DROP TABLE record").status()).isEqualTo(400);
    assertThat(call(1, "filter[title][eq]", "a\0").status()).isEqualTo(400);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "missing"})
  void reportsVersionBeforeOtherErrors(String field) throws Exception {
    var query = field.isEmpty() ? new String[0] : new String[] {"filter[" + field + "][eq]", "1"};
    assertThat(call(2, query).status()).isEqualTo(404);
    assertThat(call(2, query).body().at("/error/code").stringValue())
        .isEqualTo("SCHEMA_VERSION_NOT_FOUND");
    fixture.schema(project, 2);
    fixture.field(project, 2, 0, "heading", "string");
    fixture.activate(project, 2);
    fixture.removeOtherVersions(project, 2);
    var gone = call(1, query);
    assertThat(gone.status()).isEqualTo(410);
    assertThat(gone.body().at("/error/details/latest_version").intValue()).isEqualTo(2);
    assertThat(gone.body().at("/error/details/latest_path").stringValue())
        .isEqualTo("/api/projects/" + project + "/v2/records");
    assertThat(call(2).body().get("data")).isEmpty();
  }

  @Test
  void failsWholePageWhenOneSourceIsUnknown() throws Exception {
    fixture.record(project, 1, UUID.randomUUID(), null, "{}", null);
    var reply = call(1);
    assertThat(reply.status()).isEqualTo(503);
    assertThat(reply.body().at("/error/code").stringValue()).isEqualTo("SOURCES_UNAVAILABLE");
    // 응답에 포함되지 않는 레코드의 출처는 묻지 않는다.
    assertThat(numbers(ok("limit", "5"))).hasSize(5);
  }

  @Test
  void releasesDatabaseConnectionBeforeCallingControl() throws Exception {
    var active = new AtomicInteger(-1);
    PEERS.onResolve(() -> active.set(pool.getHikariPoolMXBean().getActiveConnections()));
    try {
      ok("");
    } finally {
      PEERS.onResolve(() -> {});
    }
    assertThat(active).hasValue(0);
  }

  @ParameterizedTest
  @ValueSource(strings = {"filter[price][eq]=9", "filter%5Bprice%5D%5Beq%5D=9"})
  void acceptsRawAndEncodedBracketsOverHttp(String query) throws Exception {
    var response = raw("/api/projects/" + project + "/v1/records?" + query);
    assertThat(response).startsWith("HTTP/1.1 200").contains("\"returned_count\":1");
  }

  private String raw(String target) throws Exception {
    try (var socket = new Socket("127.0.0.1", port)) {
      var request =
          "GET "
              + target
              + " HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\nAuthorization: "
              + PEERS.bearerToken()
              + "\r\n\r\n";
      socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
      return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  private String field(int order, String name, String type) {
    return fixture.field(project, 1, order, name, type).toString();
  }

  private void add(String... values) {
    var pairs = new ArrayList<String>();
    for (int i = 0; i < values.length; i++) pairs.add("\"" + fields[i] + "\":" + values[i]);
    var body = "{" + String.join(",", pairs) + "}";
    ids.add(fixture.record(project, 1, projectSource, null, body, null));
  }

  private JsonNode ok(String... query) throws Exception {
    var reply = call(1, query.length == 1 ? new String[0] : query);
    assertThat(reply.status()).as(reply.body().toString()).isEqualTo(200);
    return reply.body();
  }

  private Reply call(int version, String... query) throws Exception {
    var request =
        get("/api/projects/{p}/v{v}/records", project, version)
            .header("Authorization", PEERS.bearerToken());
    for (int i = 0; i < query.length; i += 2) request.queryParam(query[i], query[i + 1]);
    var response = mvc.perform(request).andReturn().getResponse();
    return new Reply(response.getStatus(), json.readTree(response.getContentAsByteArray()));
  }

  private List<Integer> numbers(JsonNode body) {
    return body.get("data")
        .valueStream()
        .map(row -> ids.indexOf(row.get("record_id").longValue()) + 1)
        .toList();
  }

  private static List<Integer> parse(String numbers) {
    return numbers == null
        ? List.of()
        : List.of(numbers.split(" ")).stream().map(Integer::valueOf).toList();
  }

  private static PeerServices startPeers() {
    try {
      return new PeerServices();
    } catch (Exception failure) {
      throw new ExceptionInInitializerError(failure);
    }
  }
}
