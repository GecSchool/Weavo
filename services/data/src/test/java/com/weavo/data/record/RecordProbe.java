package com.weavo.data.record;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.weavo.data.PeerServices;
import com.weavo.data.key.application.KeyService;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 레코드 시나리오를 실제 HTTP 경계와 DB·Redis로 실행한다. */
public final class RecordProbe {
  private final MockMvc mvc;
  private final ObjectMapper json;
  private final PeerServices peers;
  private final KeyService keys;
  private final StringRedisTemplate redis;
  private final RecordFixture fixture;

  public RecordProbe(
      MockMvc mvc,
      ObjectMapper json,
      JdbcClient db,
      PeerServices peers,
      KeyService keys,
      StringRedisTemplate redis) {
    this.mvc = mvc;
    this.json = json;
    this.peers = peers;
    this.keys = keys;
    this.redis = redis;
    fixture = new RecordFixture(db);
  }

  public Object detail(JsonNode input) throws Exception {
    if (!input.path("single").booleanValue()) throw new IllegalArgumentException("단건 조회만 지원합니다.");
    var requested = fixture.publish();
    var owner = input.path("scopeMismatch").booleanValue() ? fixture.publish() : requested;
    long record = addRecord(owner);
    // 소유 프로젝트에서는 보여야 다른 프로젝트의 404가 의미를 갖는다.
    if (asUser(owner, "/" + record).getStatus() != 200) throw new AssertionError("레코드를 읽지 못했습니다.");
    int status = asUser(requested, "/" + record).getStatus();
    if (status != 200 && status != 404) throw new AssertionError("HTTP " + status);
    return Map.of("recordReturned", status == 200);
  }

  public Object web(JsonNode input) throws Exception {
    var project = fixture.publish();
    long published = addRecord(project);
    fixture.record(project, 1, UUID.randomUUID(), UUID.randomUUID(), "{}", null);
    var key = keys.issue(project, "웹 조회와 무관한 키").id();
    var response = asUser(project, "");
    var data = json.readTree(response.getContentAsByteArray()).path("data");
    return Map.of(
        "http",
        response.getStatus(),
        "keyCharges",
        charges(key),
        "publishedOnly",
        data.size() == 1 && data.get(0).path("record_id").longValue() == published);
  }

  public Object key(JsonNode input) throws Exception {
    var project = fixture.publish();
    addRecord(project);
    var issued = keys.issue(project, "외부 조회");
    peers.watch(issued.secret());
    var response =
        mvc.perform(
                get("/api/projects/{p}/v1/records", project).header("X-API-Key", issued.secret()))
            .andReturn()
            .getResponse();
    return Map.of(
        "http",
        response.getStatus(),
        "keyCharges",
        charges(issued.id()),
        "rawKeyForwarded",
        peers.watchedValueReceived());
  }

  public Object cursor(JsonNode input) throws Exception {
    var project = fixture.publish();
    addRecord(project);
    addRecord(project);
    var first = json.readTree(asUser(project, "?limit=1").getContentAsByteArray());
    var next = "?limit=1&cursor=" + first.at("/meta/next_cursor").stringValue();
    // 데이터가 그대로면 이어져야 변경 후의 거절이 의미를 갖는다.
    if (asUser(project, next).getStatus() != 200) throw new AssertionError("다음 페이지를 읽지 못했습니다.");
    if (input.path("oldDatasetRevision").booleanValue()) fixture.bumpRevision(project);
    return Map.of("restartRequired", asUser(project, next).getStatus() == 409);
  }

  private int charges(UUID key) {
    var count = redis.opsForValue().get("weavo:data:limit:" + key);
    return count == null ? 0 : Integer.parseInt(count);
  }

  private long addRecord(UUID project) {
    var source = UUID.randomUUID();
    peers.mapSource(source, UUID.randomUUID());
    return fixture.record(project, 1, source, null, "{}", null);
  }

  private MockHttpServletResponse asUser(UUID project, String path) throws Exception {
    return mvc.perform(
            get("/api/projects/" + project + "/v1/records" + path)
                .header("Authorization", peers.bearerToken()))
        .andReturn()
        .getResponse();
  }
}
