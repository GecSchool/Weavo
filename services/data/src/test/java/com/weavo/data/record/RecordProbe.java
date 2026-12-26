package com.weavo.data.record;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.weavo.data.PeerServices;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;

/** 레코드 시나리오를 실제 HTTP 경계와 DB로 실행한다. */
public final class RecordProbe {
  private final MockMvc mvc;
  private final PeerServices peers;
  private final RecordFixture fixture;

  public RecordProbe(MockMvc mvc, JdbcClient db, PeerServices peers) {
    this.mvc = mvc;
    this.peers = peers;
    fixture = new RecordFixture(db);
  }

  public Object detail(JsonNode input) throws Exception {
    if (!input.path("single").booleanValue()) throw new IllegalArgumentException("단건 조회만 지원합니다.");
    var requested = publish();
    var owner = input.path("scopeMismatch").booleanValue() ? publish() : requested;
    var source = UUID.randomUUID();
    peers.mapSource(source, UUID.randomUUID());
    long record = fixture.record(owner, 1, source, null, "{}", null);
    // 소유 프로젝트에서는 보여야 다른 프로젝트의 404가 의미를 갖는다.
    if (read(owner, record) != 200) throw new AssertionError("레코드를 읽지 못했습니다.");
    int status = read(requested, record);
    if (status != 200 && status != 404) throw new AssertionError("HTTP " + status);
    return Map.of("recordReturned", status == 200);
  }

  private UUID publish() {
    var project = UUID.randomUUID();
    fixture.activate(project, 1);
    fixture.schema(project, 1);
    fixture.field(project, 1, 0, "title", "string");
    return project;
  }

  private int read(UUID project, long record) throws Exception {
    return mvc.perform(
            get("/api/projects/{p}/v1/records/{r}", project, record)
                .header("Authorization", peers.bearerToken()))
        .andReturn()
        .getResponse()
        .getStatus();
  }
}
