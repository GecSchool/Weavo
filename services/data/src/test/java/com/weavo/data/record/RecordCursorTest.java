package com.weavo.data.record;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.weavo.data.PeerServices;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
class RecordCursorTest {
  private static final PeerServices PEERS = startPeers();

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired JdbcClient db;
  private final UUID project = UUID.randomUUID();
  private final UUID projectSource = UUID.randomUUID();
  private RecordFixture fixture;

  private record Reply(int status, JsonNode body) {
    String cursor() {
      return body.at("/meta/next_cursor").asString(null);
    }
  }

  @DynamicPropertySource
  static void peers(DynamicPropertyRegistry registry) {
    PEERS.register(registry);
  }

  @AfterAll
  static void stop() {
    PEERS.close();
  }

  /** 동률, null, 빈 문자열, double과 마이크로초로는 구분되지 않는 값을 섞는다. */
  @BeforeEach
  void publish() {
    fixture = new RecordFixture(db);
    fixture.activate(project, 1);
    fixture.schema(project, 1);
    var title = fixture.field(project, 1, 0, "title", "string");
    var price = fixture.field(project, 1, 1, "price", "number");
    var at = fixture.field(project, 1, 2, "at", "datetime");
    var open = fixture.field(project, 1, 3, "open", "boolean");
    PEERS.mapSource(projectSource, UUID.randomUUID());
    var rows =
        new String[][] {
          {"\"b\"", "12345678901234567890.2", "\"2026-01-01T00:00:00.000000002Z\"", "true"},
          {"null", "null", "null", "null"},
          {"\"\"", "12345678901234567890.1", "\"2026-01-01T00:00:00.000000001Z\"", "false"},
          {"\"b\"", "12345678901234567890.1", "\"2026-01-01T00:00:00Z\"", "true"},
          {"\"가\"", "-1", "\"2026-01-01T00:00:00.000000001Z\"", "null"},
          {"null", "null", "null", "false"},
          {"\"B\"", "12345678901234567890.10", "\"2025-01-01T00:00:00Z\"", "true"}
        };
    for (var row : rows)
      add(
          "{\"%s\":%s,\"%s\":%s,\"%s\":%s,\"%s\":%s}"
              .formatted(title, row[0], price, row[1], at, row[2], open, row[3]));
  }

  static Stream<Arguments> everyOrder() {
    return Stream.of("record_id", "title", "price", "at", "open", "collected_at", "source_url")
        .flatMap(field ->
            Stream.of("asc", "desc")
                .flatMap(
                    order -> Stream.of(1, 2, 3).map(limit -> Arguments.of(field, order, limit))));
  }

  @ParameterizedTest
  @MethodSource("everyOrder")
  void pagesMatchTheUndividedList(String field, String order, int limit) throws Exception {
    var sort = new String[] {"sort_by", field, "sort_order", order};
    var whole = ids(call(sort).body());
    assertThat(whole).hasSize(7);
    assertThat(walk(limit, sort)).isEqualTo(whole);
  }

  @Test
  void keepsFiltersAcrossPages() throws Exception {
    var query = new String[] {"filter[title][eq]", "b", "sort_by", "price", "sort_order", "desc"};
    assertThat(walk(1, query)).isEqualTo(ids(call(query).body())).hasSize(2);
  }

  @Test
  void acceptsDifferentPageSizeFieldsAndFilterOrder() throws Exception {
    var first =
        call("limit", "1", "filter[price][gt]", "0", "filter[title][is_null]", "false").cursor();
    var next =
        call(
            "limit",
            "2",
            "fields",
            "title",
            "filter[title][is_null]",
            "false",
            "filter[price][gt]",
            "0",
            "cursor",
            first);
    assertThat(next.status()).isEqualTo(200);
    assertThat(next.body().get("data")).hasSize(2);
  }

  @Test
  void continuesAfterVeryLongSortValue() throws Exception {
    var title =
        db.sql("SELECT field_id FROM schema_field WHERE project_id = ? AND api_name = 'title'")
            .param(project)
            .query(UUID.class)
            .single();
    add("{\"" + title + "\":\"" + "가".repeat(20_000) + "\"}");
    var first = call("limit", "1", "sort_by", "title", "sort_order", "desc");
    assertThat(first.body().at("/data/0/title").stringValue()).hasSize(20_000);
    assertThat(first.cursor()).hasSizeLessThan(300);
    assertThat(walk(1, "sort_by", "title", "sort_order", "desc")).hasSize(8);
  }

  @Test
  void rejectsChangedConditions() throws Exception {
    var cursor = call("limit", "1", "sort_by", "price", "filter[price][gt]", "0").cursor();
    var changed =
        new String[][] {
          {"sort_by", "price", "filter[price][gt]", "1"},
          {"sort_by", "price", "filter[price][gte]", "0"},
          {"sort_by", "price"},
          {"sort_by", "title", "filter[price][gt]", "0"},
          {"sort_by", "price", "sort_order", "desc", "filter[price][gt]", "0"},
          {"sort_by", "price", "filter[price][gt]", "0", "filter[open][eq]", "true"}
        };
    for (var query : changed) {
      var with = Stream.concat(Stream.of(query), Stream.of("cursor", cursor));
      expectError(call(with.toArray(String[]::new)), 409, "CURSOR_CONDITIONS_CHANGED");
    }
    var other = fixture.publish();
    expectError(
        send(other, 1, "sort_by", "record_id", "cursor", call("limit", "1").cursor()),
        409,
        "CURSOR_CONDITIONS_CHANGED");
  }

  @Test
  void rejectsCursorAfterDataChanged() throws Exception {
    var cursor = call("limit", "1").cursor();
    fixture.bumpRevision(project);
    expectError(call("cursor", cursor), 409, "DATASET_CHANGED");
    assertThat(call().status()).isEqualTo(200);
  }

  @Test
  void restartsInsteadOfEndingWhenTheLastRecordIsMissing() throws Exception {
    var first = call("limit", "1");
    db.sql("DELETE FROM record WHERE project_id = ? AND record_id = ?")
        .param(project)
        .param(ids(first.body()).getFirst())
        .update();
    expectError(call("cursor", first.cursor()), 409, "DATASET_CHANGED");
  }

  @Test
  void rejectsInvalidCursorButReportsVersionFirst() throws Exception {
    var cursor = call("limit", "1").cursor();
    for (var invalid : new String[] {"", "abc", "a.b", cursor + "A", "A" + cursor})
      expectError(call("cursor", invalid), 400, "INVALID_REQUEST");
    expectError(send(project, 2, "cursor", "abc"), 404, "SCHEMA_VERSION_NOT_FOUND");

    fixture.schema(project, 2);
    fixture.field(project, 2, 0, "title", "string");
    fixture.activate(project, 2);
    fixture.removeOtherVersions(project, 2);
    for (var old : new String[] {"abc", cursor})
      expectError(send(project, 1, "cursor", old), 410, "SCHEMA_VERSION_GONE");
    expectError(send(project, 2, "cursor", cursor), 409, "CURSOR_CONDITIONS_CHANGED");
  }

  private List<Long> walk(int limit, String... query) throws Exception {
    var found = new ArrayList<Long>();
    String cursor = null;
    do {
      var parameters = new ArrayList<>(List.of(query));
      parameters.addAll(List.of("limit", Integer.toString(limit)));
      if (cursor != null) parameters.addAll(List.of("cursor", cursor));
      var page = call(parameters.toArray(String[]::new));
      assertThat(page.status()).as(page.body().toString()).isEqualTo(200);
      var rows = ids(page.body());
      assertThat(rows).isNotEmpty().hasSizeLessThanOrEqualTo(limit);
      found.addAll(rows);
      cursor = page.cursor();
      assertThat(page.body().at("/meta/has_more").booleanValue()).isEqualTo(cursor != null);
      assertThat(found).hasSizeLessThanOrEqualTo(20);
    } while (cursor != null);
    return found;
  }

  private void add(String values) {
    fixture.record(project, 1, projectSource, null, values, null);
  }

  private static List<Long> ids(JsonNode body) {
    return body.get("data").valueStream().map(row -> row.get("record_id").longValue()).toList();
  }

  private Reply call(String... query) throws Exception {
    return send(project, 1, query);
  }

  private Reply send(UUID project, int version, String... query) throws Exception {
    var request =
        get("/api/projects/{p}/v{v}/records", project, version)
            .header("Authorization", PEERS.bearerToken());
    for (int i = 0; i < query.length; i += 2) request.queryParam(query[i], query[i + 1]);
    var response = mvc.perform(request).andReturn().getResponse();
    return new Reply(response.getStatus(), json.readTree(response.getContentAsByteArray()));
  }

  private static void expectError(Reply reply, int status, String code) {
    assertThat(reply.status()).as(reply.body().toString()).isEqualTo(status);
    assertThat(reply.body().at("/error/code").stringValue()).isEqualTo(code);
  }

  private static PeerServices startPeers() {
    try {
      return new PeerServices();
    } catch (Exception failure) {
      throw new ExceptionInInitializerError(failure);
    }
  }
}
