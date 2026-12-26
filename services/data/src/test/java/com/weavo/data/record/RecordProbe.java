package com.weavo.data.record;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.weavo.data.PeerServices;
import com.weavo.data.key.application.KeyService;
import java.util.ArrayList;
import java.util.List;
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

  public Object query(JsonNode input) throws Exception {
    var project = UUID.randomUUID();
    var title = fixture.publish(project);
    var links = Map.of("A", UUID.randomUUID(), "B", UUID.randomUUID());
    var shared = Map.of("A", UUID.randomUUID(), "B", UUID.randomUUID());
    peers.mapProject(
        project, 1, Map.of(links.get("A"), shared.get("A"), links.get("B"), shared.get("B")));
    var text = input.path("text").stringValue();
    for (var row :
        new String[] {
          "A:" + text + " 1", "B:" + text + " 9", "A:기타", "A:" + text + " 3", "A:" + text + " 2"
        }) {
      var parts = row.split(":");
      fixture.record(
          project, 1, links.get(parts[0]), null, "{\"" + title + "\":\"" + parts[1] + "\"}", null);
    }
    var data =
        list(
            project,
            "filter[source_id][eq]",
            shared.get(input.path("source").stringValue()).toString(),
            "filter[title][contains]",
            text,
            "sort_by",
            "title",
            "sort_order",
            input.path("order").stringValue(),
            "limit",
            input.path("limit").asString());
    var titles = data.valueStream().map(row -> row.get("title").stringValue()).toList();
    var names =
        data.valueStream()
            .map(row -> UUID.fromString(row.get("source_id").stringValue()))
            .map(id -> id.equals(shared.get("A")) ? "A" : id.equals(shared.get("B")) ? "B" : "?")
            .toList();
    return Map.of(
        "sources", names,
        "sorted", titles.equals(List.of(text + " 3", text + " 2")),
        "matchesAll", titles.stream().allMatch(value -> value.contains(text)));
  }

  public Object mapping(JsonNode input) throws Exception {
    var shared = UUID.randomUUID();
    var projects = new ArrayList<UUID>();
    var own = new ArrayList<List<Long>>();
    for (int i = 0; i < input.path("links").size(); i++) {
      var project = fixture.publish();
      var link = UUID.randomUUID();
      var unrelated = UUID.randomUUID();
      peers.mapProject(project, 1, Map.of(link, shared, unrelated, UUID.randomUUID()));
      // 다른 출처의 레코드가 앞에 있어도 페이지가 요청한 출처로 채워져야 한다.
      for (int n = 0; n < 2; n++) fixture.record(project, 1, unrelated, null, "{}", null);
      var ids = new ArrayList<Long>();
      for (int n = 0; n < 2; n++) ids.add(fixture.record(project, 1, link, null, "{}", null));
      projects.add(project);
      own.add(ids);
    }
    int foreign = 0;
    boolean filled = true;
    for (int i = 0; i < projects.size(); i++) {
      var rows =
          list(projects.get(i), "filter[source_id][eq]", shared.toString(), "limit", "2")
              .valueStream()
              .map(row -> row.get("record_id").longValue())
              .toList();
      for (var id : rows) if (!own.get(i).contains(id)) foreign++;
      filled &= rows.equals(own.get(i));
    }
    return Map.of("foreignRecords", foreign, "filteredBeforePaging", filled);
  }

  private JsonNode list(UUID project, String... query) throws Exception {
    var request =
        get("/api/projects/{p}/v1/records", project).header("Authorization", peers.bearerToken());
    for (int i = 0; i < query.length; i += 2) request.queryParam(query[i], query[i + 1]);
    var response = mvc.perform(request).andReturn().getResponse();
    if (response.getStatus() != 200) throw new AssertionError("HTTP " + response.getStatus());
    return json.readTree(response.getContentAsByteArray()).get("data");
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
