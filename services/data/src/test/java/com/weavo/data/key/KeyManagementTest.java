package com.weavo.data.key;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.weavo.data.PeerServices;
import com.weavo.data.access.KeyUsage;
import com.weavo.data.access.ProjectKeys;
import com.weavo.data.key.application.KeyService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class KeyManagementTest {
  private static final PeerServices PEERS = startPeers();

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired JdbcClient db;
  @Autowired KeyService service;
  @Autowired ProjectKeys keys;
  @Autowired KeyUsage usage;
  @Autowired TransactionTemplate transactions;
  private final UUID project = UUID.randomUUID();
  private final String root = "/api/projects/" + project + "/keys";

  @DynamicPropertySource
  static void peers(DynamicPropertyRegistry registry) {
    PEERS.register(registry);
  }

  @AfterAll
  static void stop() {
    PEERS.close();
  }

  @Test
  void issuesForNewProjectAndStoresOnlyTheHash(CapturedOutput output) throws Exception {
    var issued = issue("보고서");
    var secret = issued.get("secret").stringValue();
    var id = UUID.fromString(issued.get("key_id").stringValue());

    assertThat(issued.propertyNames()).containsExactlyInAnyOrder("key_id", "secret");
    assertThat(secret).matches("[A-Za-z0-9_-]{43}");
    assertThat(keys.findActiveKey(project, secret)).contains(id);
    var row =
        db.sql("SELECT * FROM api_key WHERE key_id = ?").param(id).query().singleRow().toString();
    assertThat(row).contains("보고서").doesNotContain(secret);
    assertThat(state()).isEqualTo("ACTIVE");

    call(delete(root + "/" + id)).andExpect(status().isNoContent());
    assertThat(output)
        .contains("API key issued project_id=" + project + " key_id=" + id)
        .contains("API key revoked project_id=" + project + " key_id=" + id)
        .doesNotContain(secret);
  }

  @Test
  void listsOnlyActiveKeysOfTheProjectWithoutSecrets() throws Exception {
    var kept = issue("b").get("key_id").stringValue();
    var first = issue("a").get("key_id").stringValue();
    var revoked = issue("c").get("key_id").stringValue();
    service.issue(UUID.randomUUID(), "other");
    call(delete(root + "/" + revoked)).andExpect(status().isNoContent());

    var body = call(get(root)).andExpect(status().isOk()).andReturn().getResponse();
    var listed = json.readTree(body.getContentAsByteArray()).get("keys");
    assertThat(listed.valueStream().map(key -> key.get("key_id").stringValue()))
        .containsExactly(first, kept);
    for (var key : listed) {
      assertThat(key.propertyNames()).containsExactlyInAnyOrder("key_id", "name", "last_used_at");
      assertThat(key.get("last_used_at").isNull()).isTrue();
    }
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "WEAVO_TEST_REDIS_PORT", matches = "[0-9]+")
  void showsLastUseAsUtcTimestamp() throws Exception {
    var id = UUID.fromString(issue("used").get("key_id").stringValue());
    var before = Instant.now().minusMillis(1);
    usage.recordUse(id);
    var body = call(get(root)).andReturn().getResponse().getContentAsByteArray();
    var value = json.readTree(body).at("/keys/0/last_used_at").stringValue();
    assertThat(value).endsWith("Z");
    assertThat(Instant.parse(value)).isBetween(before, Instant.now());
  }

  @Test
  void revokesOnlyKeysOfTheProjectAndAcceptsRepeats() throws Exception {
    var id = issue("mine").get("key_id").stringValue();
    var other = service.issue(UUID.randomUUID(), "other");

    call(delete(root + "/" + other.id()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.error.code").value("KEY_NOT_FOUND"));
    call(delete(root + "/" + UUID.randomUUID())).andExpect(status().isNotFound());
    call(delete(root + "/invalid")).andExpect(status().isBadRequest());
    assertThat(revokedAt(other.id())).isNull();

    call(delete(root + "/" + id)).andExpect(status().isNoContent());
    var revokedAt = revokedAt(UUID.fromString(id));
    assertThat(revokedAt).isNotNull();
    call(delete(root + "/" + id)).andExpect(status().isNoContent());
    assertThat(revokedAt(UUID.fromString(id))).isEqualTo(revokedAt);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"{}", "{\"name\":null}", "{\"name\":\"  \"}", "{\"name\":\"a\\u0000\"}", "{"})
  void rejectsInvalidNames(String body) throws Exception {
    call(post(root).contentType("application/json").content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
    assertThat(keyCount()).isZero();
  }

  @Test
  void rejectsDeletedProjectWithoutReopeningIt() throws Exception {
    db.sql("INSERT INTO project_data_state(project_id, write_state) VALUES (?, 'DELETED')")
        .param(project)
        .update();
    call(post(root).contentType("application/json").content("{\"name\":\"late\"}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error.code").value("PROJECT_DELETED"));
    assertThat(state()).isEqualTo("DELETED");
    assertThat(keyCount()).isZero();
  }

  @Test
  void issueWaitingForDeletionDoesNotLeaveKey() throws Exception {
    service.issue(project, "before");
    var waiting =
        transactions.execute(tx -> {
          db.sql("UPDATE project_data_state SET write_state = 'DELETED' WHERE project_id = ?")
              .param(project)
              .update();
          db.sql("DELETE FROM api_key WHERE project_id = ?").param(project).update();
          var issue = CompletableFuture.supplyAsync(() -> service.issue(project, "late"));
          awaitBlockedByThisTransaction();
          return issue;
        });
    assertThatThrownBy(() -> waiting.get(10, TimeUnit.SECONDS))
        .isInstanceOf(ExecutionException.class)
        .hasCauseInstanceOf(KeyService.ProjectDeleted.class);
    assertThat(keyCount()).isZero();
  }

  @Test
  void concurrentFirstIssuesBothSucceed() throws Exception {
    var issues =
        List.of("one", "two", "three").stream()
            .map(name -> CompletableFuture.supplyAsync(() -> service.issue(project, name)))
            .toList();
    for (var issue : issues) issue.get(10, TimeUnit.SECONDS);
    assertThat(keyCount()).isEqualTo(3);
  }

  private void awaitBlockedByThisTransaction() {
    var deadline = Instant.now().plus(Duration.ofSeconds(10));
    while (Instant.now().isBefore(deadline)) {
      boolean blocked =
          db.sql(
                  """
                  SELECT EXISTS (SELECT 1 FROM pg_locks
                      WHERE NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid)))
                  """)
              .query(Boolean.class)
              .single();
      if (blocked) return;
      Thread.onSpinWait();
    }
    throw new AssertionError("발급 요청이 프로젝트 잠금을 기다리지 않았습니다.");
  }

  private JsonNode issue(String name) throws Exception {
    var body = json.writeValueAsBytes(java.util.Map.of("name", name));
    var response =
        call(post(root).contentType("application/json").content(body))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse();
    return json.readTree(response.getContentAsByteArray());
  }

  private ResultActions call(MockHttpServletRequestBuilder request) throws Exception {
    return mvc.perform(request.header("Authorization", PEERS.bearerToken()));
  }

  private String state() {
    return db.sql("SELECT write_state FROM project_data_state WHERE project_id = ?")
        .param(project)
        .query(String.class)
        .single();
  }

  private int keyCount() {
    return db.sql("SELECT count(*) FROM api_key WHERE project_id = ?")
        .param(project)
        .query(Integer.class)
        .single();
  }

  private Object revokedAt(UUID id) {
    return db.sql("SELECT revoked_at FROM api_key WHERE key_id = ?")
        .param(id)
        .query()
        .singleRow()
        .get("revoked_at");
  }

  private static PeerServices startPeers() {
    try {
      return new PeerServices();
    } catch (Exception failure) {
      throw new ExceptionInInitializerError(failure);
    }
  }
}
