package com.weavo.data.key;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.weavo.data.PeerServices;
import com.weavo.data.record.RecordFixture;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 키 시나리오를 실제 HTTP 경계와 DB·Redis로 실행한다. */
public final class KeyProbe {
  private final MockMvc mvc;
  private final ObjectMapper json;
  private final PeerServices peers;
  private final RecordFixture fixture;

  public KeyProbe(MockMvc mvc, ObjectMapper json, JdbcClient db, PeerServices peers) {
    this.mvc = mvc;
    this.json = json;
    this.peers = peers;
    fixture = new RecordFixture(db);
  }

  public Object issue(JsonNode input) throws Exception {
    var project = UUID.randomUUID();
    var issued = issueKey(project);
    var secret = issued.path("secret").asString("");
    var list = asUser(get("/api/projects/{p}/keys", project));
    require(list, 200);
    var body = list.getContentAsString();
    if (!body.contains(issued.get("key_id").stringValue())) throw new AssertionError(body);
    return Map.of("plaintextOnIssue", !secret.isBlank(), "plaintextOnList", body.contains(secret));
  }

  public Object revoke(JsonNode input) throws Exception {
    var project = fixture.publish();
    var issued = issueKey(project);
    var secret = issued.get("secret").stringValue();
    require(read(project, secret), 200);
    if (input.path("revoked").booleanValue()) {
      require(
          asUser(delete("/api/projects/{p}/keys/{k}", project, issued.get("key_id").stringValue())),
          204);
    }
    return Map.of("allowed", read(project, secret).getStatus() != 401);
  }

  public Object quota(JsonNode input) throws Exception {
    var project = fixture.publish();
    var secret = issueKey(project).get("secret").stringValue();
    int accepted = 0;
    int last = 0;
    for (int i = 0; i < input.path("requests").intValue(); i++) {
      last = read(project, secret).getStatus();
      if (last == 200) accepted++;
    }
    return Map.of("accepted", accepted, "lastHttp", last);
  }

  public Object cachedJwks(JsonNode input) throws Exception {
    var project = UUID.randomUUID();
    require(asUser(get("/api/projects/{p}/keys", project)), 200);
    int reads = peers.jwksReads();
    int calls = peers.otherAuthCalls();
    if (reads == 0) throw new AssertionError("공개키를 읽지 않았습니다.");
    for (int i = 0; i < input.path("requests").intValue(); i++)
      require(asUser(get("/api/projects/{p}/keys", project)), 200);
    return Map.of(
        "jwksReads", peers.jwksReads() - reads, "loginChecks", peers.otherAuthCalls() - calls);
  }

  private JsonNode issueKey(UUID project) throws Exception {
    var response =
        asUser(
            post("/api/projects/{p}/keys", project)
                .contentType("application/json")
                .content("{\"name\":\"보고서\"}"));
    require(response, 201);
    return json.readTree(response.getContentAsByteArray());
  }

  private MockHttpServletResponse read(UUID project, String secret) throws Exception {
    return mvc.perform(get("/api/projects/{p}/v1/records", project).header("X-API-Key", secret))
        .andReturn()
        .getResponse();
  }

  private MockHttpServletResponse asUser(MockHttpServletRequestBuilder request) throws Exception {
    var response =
        mvc.perform(request.header("Authorization", peers.bearerToken())).andReturn().getResponse();
    response.setCharacterEncoding("UTF-8");
    return response;
  }

  private static void require(MockHttpServletResponse response, int status) {
    if (response.getStatus() != status)
      throw new AssertionError("HTTP " + response.getStatus() + ", expected " + status);
  }
}
