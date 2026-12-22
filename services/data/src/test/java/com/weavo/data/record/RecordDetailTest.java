package com.weavo.data.record;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.weavo.data.PeerServices;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
class RecordDetailTest {
  private static final PeerServices PEERS = startPeers();

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired JdbcClient db;
  private final UUID project = UUID.randomUUID();
  private final UUID projectSource = UUID.randomUUID();
  private final UUID source = UUID.randomUUID();
  private RecordFixture fixture;
  private UUID title;
  private UUID price;

  private record Reply(int status, String body) {}

  @DynamicPropertySource
  static void peers(DynamicPropertyRegistry registry) {
    PEERS.register(registry);
  }

  @AfterAll
  static void stop() {
    PEERS.close();
  }

  @BeforeEach
  void publishFirstVersion() {
    fixture = new RecordFixture(db);
    fixture.activate(project, 1);
    fixture.schema(project, 1);
    title = fixture.field(project, 1, 0, "title", "string");
    price = fixture.field(project, 1, 1, "price", "number");
    fixture.field(project, 1, 2, "posted_on", "date");
    PEERS.mapSource(projectSource, source);
  }

  @Test
  void returnsSystemAndUserFieldsWithoutLosingPrecision() throws Exception {
    var number = "12345678901234567890.123456789012345678";
    long id =
        published(
            "{\"%s\":\"공지 \\\"1\\\"\",\"%s\":%s}".formatted(title, price, number),
            "https://a.example/1");

    var reply = read(1, id, "");
    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.body()).contains("\"price\":" + number);
    var data = json.readTree(reply.body()).get("data");
    assertThat(data.propertyNames())
        .containsExactlyInAnyOrder(
            "record_id", "source_id", "source_url", "collected_at", "title", "price", "posted_on");
    assertThat(data.get("record_id").longValue()).isEqualTo(id);
    assertThat(data.get("source_id").stringValue()).isEqualTo(source.toString());
    assertThat(data.get("source_url").stringValue()).isEqualTo("https://a.example/1");
    assertThat(data.get("collected_at").stringValue())
        .isEqualTo(RecordFixture.COLLECTED.toString());
    assertThat(data.get("title").stringValue()).isEqualTo("공지 \"1\"");
    // 저장 값에 없는 필드도 null로 드러낸다.
    assertThat(data.get("posted_on").isNull()).isTrue();
  }

  @Test
  void distinguishesNullFromEmptyText() throws Exception {
    long id = published("{\"%s\":\"\",\"%s\":null}".formatted(title, price), null);
    var data = json.readTree(read(1, id, "").body()).get("data");
    assertThat(data.get("title").stringValue()).isEmpty();
    assertThat(data.get("price").isNull()).isTrue();
    assertThat(data.get("source_url").isNull()).isTrue();
  }

  @Test
  void keepsSystemFieldsWhenFieldsAreSelected() throws Exception {
    long id = published("{\"%s\":\"a\",\"%s\":1}".formatted(title, price), null);
    var data = json.readTree(read(1, id, "?fields=price,price").body()).get("data");
    assertThat(data.propertyNames())
        .containsExactlyInAnyOrder("record_id", "source_id", "source_url", "collected_at", "price");
  }

  @ParameterizedTest
  @ValueSource(strings = {"missing", "title,missing", "", "title,", ",", "record_id", "Title"})
  void rejectsUnknownFields(String fields) throws Exception {
    long id = published("{}", null);
    expectError(read(1, id, "?fields=" + fields), 400, "INVALID_REQUEST");
    // 레코드가 없어도 잘못된 입력을 먼저 알린다.
    expectError(read(1, Long.MAX_VALUE, "?fields=" + fields), 400, "INVALID_REQUEST");
  }

  @Test
  void hidesMissingForeignAndPreparedRecords() throws Exception {
    var other = UUID.randomUUID();
    fixture.activate(other, 1);
    fixture.schema(other, 1);
    long foreign = fixture.record(other, 1, projectSource, null, "{}", null);
    long prepared = fixture.record(project, 1, projectSource, UUID.randomUUID(), "{}", null);
    for (long id : new long[] {foreign, prepared, Long.MAX_VALUE})
      expectError(read(1, id, ""), 404, "RECORD_NOT_FOUND");
  }

  @Test
  void servesOnlyTheActiveVersionBeforeAndAfterReplacement() throws Exception {
    long old = published("{\"%s\":\"old\"}".formatted(title), null);
    var job = UUID.randomUUID();
    fixture.schema(project, 2);
    var heading = fixture.field(project, 2, 0, "heading", "string");
    long next =
        fixture.record(project, 2, projectSource, job, "{\"" + heading + "\":\"new\"}", null);

    assertThat(read(1, old, "").status()).isEqualTo(200);
    expectError(read(1, next, ""), 404, "RECORD_NOT_FOUND");
    expectError(read(2, next, ""), 404, "SCHEMA_VERSION_NOT_FOUND");

    db.sql("UPDATE record SET prepare_job_id = NULL WHERE prepare_job_id = ?").param(job).update();
    fixture.activate(project, 2);
    fixture.removeOtherVersions(project, 2);

    // 종료된 버전은 레코드 유무나 fields 오류보다 먼저 알린다.
    for (var query : new String[] {"", "?fields=missing"}) {
      var error = expectError(read(1, old, query), 410, "SCHEMA_VERSION_GONE");
      assertThat(error.at("/details/latest_version").intValue()).isEqualTo(2);
      assertThat(error.at("/details/latest_path").stringValue())
          .isEqualTo("/api/projects/" + project + "/v2/records/" + old);
    }
    expectError(read(2, old, ""), 404, "RECORD_NOT_FOUND");
    var data = json.readTree(read(2, next, "").body()).get("data");
    assertThat(data.get("heading").stringValue()).isEqualTo("new");
    assertThat(data.has("title")).isFalse();
  }

  @Test
  void reportsNoVersionForUnpublishedAndDeletedProjects() throws Exception {
    long id = published("{}", null);
    expectError(read(0, id, ""), 404, "SCHEMA_VERSION_NOT_FOUND");
    expectError(read(2, id, ""), 404, "SCHEMA_VERSION_NOT_FOUND");
    db.sql("UPDATE project_data_state SET write_state = 'DELETED' WHERE project_id = ?")
        .param(project)
        .update();
    expectError(read(1, id, ""), 404, "SCHEMA_VERSION_NOT_FOUND");

    var unpublished = UUID.randomUUID();
    expectError(read(unpublished, "1", "1", ""), 404, "SCHEMA_VERSION_NOT_FOUND");
    fixture.activate(unpublished, null);
    expectError(read(unpublished, "1", "1", ""), 404, "SCHEMA_VERSION_NOT_FOUND");
  }

  @Test
  void doesNotTreatPublishedVersionWithoutFieldsAsEmptyRecord() throws Exception {
    long id = published("{}", null);
    db.sql("DELETE FROM schema_field WHERE project_id = ?").param(project).update();
    expectError(read(1, id, ""), 503, "DATA_UNAVAILABLE");
  }

  @Test
  void rejectsNumbersOutsideTheirRange() throws Exception {
    expectError(read(project, "2147483648", "1", ""), 400, "INVALID_REQUEST");
    expectError(read(project, "1", "9223372036854775808", ""), 400, "INVALID_REQUEST");
  }

  @Test
  void failsWhenControlCannotResolveTheSource() throws Exception {
    long id = fixture.record(project, 1, UUID.randomUUID(), null, "{}", null);
    var error = expectError(read(1, id, ""), 503, "SOURCES_UNAVAILABLE");
    assertThat(error.get("retryable").booleanValue()).isTrue();
  }

  private long published(String values, String url) {
    return fixture.record(project, 1, projectSource, null, values, url);
  }

  private Reply read(int version, long record, String query) throws Exception {
    return read(project, Integer.toString(version), Long.toString(record), query);
  }

  private Reply read(UUID project, String version, String record, String query) throws Exception {
    var response =
        mvc.perform(
                get("/api/projects/" + project + "/v" + version + "/records/" + record + query)
                    .header("Authorization", PEERS.bearerToken()))
            .andReturn()
            .getResponse();
    response.setCharacterEncoding("UTF-8");
    return new Reply(response.getStatus(), response.getContentAsString());
  }

  private JsonNode expectError(Reply reply, int status, String code) {
    assertThat(reply.status()).as(reply.body()).isEqualTo(status);
    var error = json.readTree(reply.body()).get("error");
    assertThat(error.get("code").stringValue()).isEqualTo(code);
    return error;
  }

  private static PeerServices startPeers() {
    try {
      return new PeerServices();
    } catch (Exception failure) {
      throw new ExceptionInInitializerError(failure);
    }
  }
}
