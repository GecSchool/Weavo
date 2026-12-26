package com.weavo.data.record;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.weavo.data.PeerServices;
import com.zaxxer.hikari.HikariDataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
class RecordSourceTest {
  // Java의 UUID.compareTo는 부호 있는 비교라 ffff…가 앞서지만 문자열 순서로는 뒤다.
  private static final UUID LOW = UUID.fromString("10000000-0000-4000-8000-000000000001");
  private static final UUID HIGH = UUID.fromString("f0000000-0000-4000-8000-000000000001");
  private static final PeerServices PEERS = startPeers();

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired JdbcClient db;
  @Autowired HikariDataSource pool;
  private final UUID project = UUID.randomUUID();
  private final UUID highLink = UUID.randomUUID();
  private final UUID lowLink = UUID.randomUUID();
  private final UUID secondLowLink = UUID.randomUUID();
  private final Map<UUID, UUID> links = Map.of(highLink, HIGH, lowLink, LOW, secondLowLink, LOW);
  private final List<Long> ids = new ArrayList<>();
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

  @AfterEach
  void resetPeers() {
    PEERS.afterMappings(() -> {});
  }

  @BeforeEach
  void publish() {
    fixture = new RecordFixture(db);
    fixture.publish(project);
    for (var link : List.of(highLink, lowLink, highLink, secondLowLink, lowLink))
      ids.add(fixture.record(project, 1, link, null, "{}", null));
    PEERS.mapProject(project, 3, links);
  }

  @ParameterizedTest
  @CsvSource({"asc,2 4 5 1 3", "desc,3 1 5 4 2"})
  void sortsAndPagesBySharedSource(String order, String expected) throws Exception {
    var sort = new String[] {"sort_by", "source_id", "sort_order", order};
    var whole = call(sort);
    assertThat(numbers(whole)).isEqualTo(expected);
    assertThat(whole.body().at("/data/0/source_id").stringValue())
        .isEqualTo((order.equals("asc") ? LOW : HIGH).toString());

    var found = new ArrayList<String>();
    String cursor = null;
    do {
      var query = new ArrayList<>(List.of(sort));
      query.addAll(List.of("limit", "1"));
      if (cursor != null) query.addAll(List.of("cursor", cursor));
      var page = call(query.toArray(String[]::new));
      found.add(numbers(page));
      cursor = page.cursor();
    } while (cursor != null && found.size() < 10);
    assertThat(String.join(" ", found)).isEqualTo(expected);
  }

  @Test
  void filtersBeforePagingAcrossEveryLinkOfTheSource() throws Exception {
    var low = LOW.toString();
    assertThat(numbers(call("filter[source_id][eq]", low))).isEqualTo("2 4 5");
    assertThat(numbers(call("filter[source_id][eq]", HIGH.toString().toUpperCase())))
        .isEqualTo("1 3");
    var first = call("filter[source_id][eq]", low, "limit", "2");
    assertThat(numbers(first)).isEqualTo("2 4");
    assertThat(numbers(call("filter[source_id][eq]", low, "cursor", first.cursor())))
        .isEqualTo("5");
    assertThat(numbers(call("filter[source_id][eq]", UUID.randomUUID().toString()))).isEmpty();
    assertThat(numbers(call("filter[source_id][is_null]", "true"))).isEmpty();
    assertThat(numbers(call("filter[source_id][is_null]", "false"))).isEqualTo("1 2 3 4 5");
  }

  @Test
  void failsWhenAnyPublicRecordHasUnknownSource() throws Exception {
    PEERS.mapProject(project, 3, Map.of(highLink, HIGH, lowLink, LOW));
    expectError(call("filter[source_id][eq]", HIGH.toString()), 503, "SOURCES_UNAVAILABLE");
    PEERS.mapProject(project, 3, Map.of());
    expectError(call("sort_by", "source_id"), 503, "SOURCES_UNAVAILABLE");
  }

  @Test
  void ignoresUnknownSourceOfPreparedRecords() throws Exception {
    fixture.record(project, 1, UUID.randomUUID(), UUID.randomUUID(), "{}", null);
    assertThat(numbers(call("filter[source_id][eq]", HIGH.toString()))).isEqualTo("1 3");
  }

  @Test
  void returnsEmptyListWhenPublishedProjectHasNoSources() throws Exception {
    var empty = fixture.publish();
    PEERS.mapProject(empty, 0, Map.of());
    var reply = send(empty, 1, "sort_by", "source_id");
    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.body().get("data")).isEmpty();
  }

  @Test
  void rejectsMappingChangedDuringTheRequest() throws Exception {
    PEERS.afterMappings(() -> PEERS.mapProject(project, 4, links));
    expectError(call("sort_by", "source_id"), 409, "SOURCE_MAPPING_CHANGED");
    PEERS.afterMappings(() -> {});
    assertThat(call("sort_by", "source_id").status()).isEqualTo(200);
  }

  @Test
  void failsWhenTheLastCheckIsUnavailable() throws Exception {
    PEERS.afterMappings(() -> PEERS.forgetProject(project));
    expectError(call("sort_by", "source_id"), 503, "SOURCES_UNAVAILABLE");
  }

  @Test
  void rejectsCursorAfterMappingChangedOnlyWhenTheConditionUsesSources() throws Exception {
    for (var id : links.keySet()) PEERS.mapSource(id, links.get(id));
    var bySource = call("sort_by", "source_id", "limit", "1").cursor();
    var byId = call("limit", "1").cursor();
    PEERS.mapProject(project, 4, links);
    expectError(call("sort_by", "source_id", "cursor", bySource), 409, "SOURCE_MAPPING_CHANGED");
    assertThat(call("cursor", byId).status()).isEqualTo(200);
  }

  @Test
  void reportsVersionAndInputErrorsBeforeControlOutage() throws Exception {
    PEERS.forgetProject(project);
    expectError(call("sort_by", "source_id"), 503, "SOURCES_UNAVAILABLE");
    expectError(send(project, 2, "sort_by", "source_id"), 404, "SCHEMA_VERSION_NOT_FOUND");
    for (var value : new String[] {"", "x", "1-1-1-1-1"})
      expectError(call("filter[source_id][eq]", value), 400, "INVALID_REQUEST");
    expectError(call("filter[source_id][contains]", "a"), 400, "INVALID_REQUEST");
    expectError(call("sort_by", "source_id", "cursor", "abc"), 400, "INVALID_REQUEST");
    fixture.schema(project, 2);
    fixture.field(project, 2, 0, "title", "string");
    fixture.activate(project, 2);
    fixture.removeOtherVersions(project, 2);
    expectError(call("sort_by", "source_id"), 410, "SCHEMA_VERSION_GONE");
  }

  @Test
  void releasesDatabaseConnectionWhileReadingMappings() throws Exception {
    var active = new AtomicInteger();
    var calls = new AtomicInteger();
    PEERS.afterMappings(() -> {
      calls.incrementAndGet();
      active.addAndGet(pool.getHikariPoolMXBean().getActiveConnections());
    });
    assertThat(call("sort_by", "source_id").status()).isEqualTo(200);
    assertThat(calls).hasValue(2);
    assertThat(active).hasValue(0);
  }

  private String numbers(Reply reply) {
    assertThat(reply.status()).as(reply.body().toString()).isEqualTo(200);
    return String.join(
        " ",
        reply
            .body()
            .get("data")
            .valueStream()
            .map(row -> Integer.toString(ids.indexOf(row.get("record_id").longValue()) + 1))
            .toList());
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
