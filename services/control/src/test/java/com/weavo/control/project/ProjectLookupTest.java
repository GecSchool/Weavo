package com.weavo.control.project;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import com.weavo.http.AccountAccessKey;
import jakarta.persistence.EntityManager;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Sql("/project.sql")
class ProjectLookupTest {
  private static final String OWNER = "fbc389d7-9e3a-4fd3-a2f2-6b120be15dbe";
  private static final String PATH = "/control/v1/projects/71c46a95-e328-47a5-92e7-a9018e5a5de6";
  private static final String WITHDRAWN = "9bf2a106-01e2-4ed2-87a0-671ce2c2e718";
  private static final String UNAVAILABLE = "fdf9399d-61d3-42c6-b35c-bf1005c1d681";
  private static HttpServer auth;
  private static RSASSASigner signer;

  @MockitoBean StringRedisTemplate redis;
  ValueOperations<String, String> values;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void emptyCache() {
    values = Mockito.mock(ValueOperations.class);
    when(redis.opsForValue()).thenReturn(values);
  }

  @Autowired MockMvc mvc;
  @Autowired JdbcClient db;
  @Autowired EntityManager entities;

  @DynamicPropertySource
  static void authStub(DynamicPropertyRegistry properties) throws Exception {
    var key = new RSAKeyGenerator(2048).keyID("test").generate();
    signer = new RSASSASigner(key);
    auth = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    auth.createContext(
        "/auth/v1/jwks",
        exchange -> {
          try (exchange) {
            var body =
                ("""
                {"keys":[%s]}
                """)
                    .formatted(key.toPublicJWK().toJSONString())
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
          }
        });
    auth.createContext(
        "/internal/v1/accounts/",
        exchange -> {
          try (exchange) {
            var user = exchange.getRequestURI().getPath().split("/")[4];
            if (!"Bearer test-service"
                .equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
              exchange.sendResponseHeaders(401, -1);
              return;
            }
            if (UNAVAILABLE.equals(user)) {
              exchange.sendResponseHeaders(503, -1);
              return;
            }
            String state = WITHDRAWN.equals(user) ? "WITHDRAWING" : "ACTIVE";
            var body =
                ("""
                {"user_id":"%s","access_status":"%s"}
                """)
                    .formatted(user, state)
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
          }
        });
    auth.start();
    properties.add("weavo.auth.origin", () -> "http://127.0.0.1:" + auth.getAddress().getPort());
    properties.add("weavo.data.token", () -> "test-data");
    properties.add("weavo.service-token", () -> "test-service");
  }

  @AfterAll
  static void stop() {
    if (auth != null) auth.stop(0);
  }

  private static String bearer(String owner, long seconds) throws Exception {
    return bearer(owner, seconds, "weavo-auth", "weavo-api");
  }

  private static String bearer(String owner, long seconds, String issuer, String audience)
      throws Exception {
    var claims =
        new JWTClaimsSet.Builder()
            .issuer(issuer)
            .audience(audience)
            .subject(owner)
            .expirationTime(Date.from(Instant.now().plusSeconds(seconds)))
            .build();
    var jwt =
        new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), claims);
    jwt.sign(signer);
    return "Bearer " + jwt.serialize();
  }

  @Test
  void analysisLookupRequiresOwnerAndReturnsRunningState() throws Exception {
    UUID analysis = UUID.randomUUID();
    db.sql(
            "INSERT INTO analysis(analysis_id,project_id,mode,current_revision,status) VALUES (?,?,'INITIAL',1,'RUNNING')")
        .params(analysis, UUID.fromString(PATH.substring(PATH.lastIndexOf('/') + 1)))
        .update();
    String url = PATH + "/analyses/" + analysis;
    mvc.perform(get(url)).andExpect(status().isUnauthorized());
    mvc.perform(get(url).header("Authorization", bearer(UUID.randomUUID().toString(), 120)))
        .andExpect(status().isNotFound());
    mvc.perform(get(url).header("Authorization", bearer(OWNER, 120)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("RUNNING"))
        .andExpect(jsonPath("$.validation_status").value("PENDING"))
        .andExpect(jsonPath("$.candidate").value(nullValue()));
  }

  @Test
  void returnsOnlyOwnerSettingsAndUnmeasuredCounts() throws Exception {
    mvc.perform(get(PATH).header("Authorization", bearer(OWNER, 120)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.email_enabled").value(true))
        .andExpect(jsonPath("$.purpose").value("학교 공지 모아보기"))
        .andExpect(jsonPath("$.current_analysis_id").value(nullValue()))
        .andExpect(jsonPath("$.sources[0].list_url").value("https://school.example/notices"))
        .andExpect(jsonPath("$.sources[0].list_item_count").value(nullValue()))
        .andExpect(jsonPath("$.owner_id").doesNotExist());
  }

  @Test
  void listsOnlyOwnedProjectsAndLimitsDeletionDetails() throws Exception {
    var list = "/control/v1/projects";
    var token = bearer(OWNER, 120);
    mvc.perform(get(list).header("Authorization", token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.projects.length()").value(1))
        .andExpect(jsonPath("$.projects[0].purpose").value("학교 공지 모아보기"))
        .andExpect(jsonPath("$.projects[0].current_job_id").value(nullValue()));
    mvc.perform(get(list).header("Authorization", bearer(UUID.randomUUID().toString(), 120)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.projects").isEmpty());
    for (var state : java.util.List.of("DELETING", "DELETE_FAILED")) {
      db.sql("UPDATE project SET status=? WHERE owner_id=?")
          .param(state)
          .param(UUID.fromString(OWNER))
          .update();
      // JDBC fixture updates bypass the persistence context shared by this test transaction.
      entities.clear();
      mvc.perform(get(list).header("Authorization", token))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.projects[0].length()").value(3))
          .andExpect(jsonPath("$.projects[0].status").value(state))
          .andExpect(jsonPath("$.projects[0].name").value("공지"))
          .andExpect(
              jsonPath("$.projects[0].project_id")
                  .value(PATH.substring(PATH.lastIndexOf('/') + 1)));
    }
  }

  @Test
  void hidesSourcesOfOtherOwnersAndDeletingProjects() throws Exception {
    var path = PATH + "/sources";
    mvc.perform(get(path).header("Authorization", bearer(UUID.randomUUID().toString(), 120)))
        .andExpect(status().isNotFound());
    db.sql("UPDATE project SET status='DELETING' WHERE owner_id=?")
        .param(UUID.fromString(OWNER))
        .update();
    mvc.perform(get(path).header("Authorization", bearer(OWNER, 120)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.error.code").value("PROJECT_NOT_FOUND"));
  }

  @Test
  void hidesOtherOwnersAndDeletingProjects() throws Exception {
    mvc.perform(get(PATH).header("Authorization", bearer(UUID.randomUUID().toString(), 120)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.error.code").value("PROJECT_NOT_FOUND"));
    db.sql("UPDATE project SET status='DELETING' WHERE owner_id=?")
        .param(UUID.fromString(OWNER))
        .update();
    mvc.perform(get(PATH).header("Authorization", bearer(OWNER, 120)))
        .andExpect(status().isNotFound());
  }

  @Test
  void rejectsExpiredTokensAndInvalidProjectIds() throws Exception {
    mvc.perform(get(PATH).header("Authorization", bearer(OWNER, -120)))
        .andExpect(status().isUnauthorized());
    mvc.perform(get("/control/v1/projects/123").header("Authorization", bearer(OWNER, 120)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
  }

  @Test
  void deniesWithdrawnAccountsAndFailsClosedOnOutage() throws Exception {
    mvc.perform(get(PATH).header("Authorization", bearer(WITHDRAWN, 120)))
        .andExpect(status().isForbidden());
    mvc.perform(get(PATH).header("Authorization", bearer(UNAVAILABLE, 120)))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.error.retryable").value(true));
  }

  @Test
  void preservesZeroIngestionCountAndOpenIssue() throws Exception {
    db.sql(
            """
            INSERT INTO job(job_id, parent_job_id, job_type, status) VALUES
            ('6a2f36b6-0524-4bdb-b66a-c6cf27aafdfc',NULL,'COLLECTION','SUCCEEDED'),
            ('15df5777-5768-45da-809d-240d36d300cc','6a2f36b6-0524-4bdb-b66a-c6cf27aafdfc','INGESTION','FAILED')
            """)
        .update();
    db.sql(
            """
            INSERT INTO job_project_result(job_id, project_source_id, status, list_item_count, normal_extracted_record_count) VALUES
            ('6a2f36b6-0524-4bdb-b66a-c6cf27aafdfc','95f7d7de-ec00-4fbe-b430-fa3a79763c18','SUCCEEDED',7,6),
            ('15df5777-5768-45da-809d-240d36d300cc','95f7d7de-ec00-4fbe-b430-fa3a79763c18','FAILED',NULL,0)
            """)
        .update();
    db.sql(
            """
            INSERT INTO source_issue(issue_id,project_id,project_source_id,code,recheck_allowed,occurred_at)
            VALUES(gen_random_uuid(),'71c46a95-e328-47a5-92e7-a9018e5a5de6','95f7d7de-ec00-4fbe-b430-fa3a79763c18','EMPTY',true,now())
            """)
        .update();
    mvc.perform(get(PATH).header("Authorization", bearer(OWNER, 120)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sources[0].list_item_count").value(7))
        .andExpect(jsonPath("$.sources[0].normal_extracted_record_count").value(0))
        .andExpect(jsonPath("$.sources[0].current_issue.recheck_allowed").value(true));
  }

  @Test
  void rejectsTokensForOtherIssuersOrAudiences() throws Exception {
    mvc.perform(get(PATH).header("Authorization", bearer(OWNER, 120, "other", "weavo-api")))
        .andExpect(status().isUnauthorized());
    mvc.perform(get(PATH).header("Authorization", bearer(OWNER, 120, "weavo-auth", "other")))
        .andExpect(status().isUnauthorized());
    Mockito.verifyNoInteractions(values);
  }

  @Test
  void cacheHitSkipsAuthAndRedisFailureFallsBackToAuth() throws Exception {
    when(values.get(AccountAccessKey.forUser(UUID.fromString(UNAVAILABLE))))
        .thenReturn("ACTIVE", "DELETED", "UNKNOWN");
    var token = bearer(UNAVAILABLE, 120);
    mvc.perform(get(PATH).header("Authorization", token)).andExpect(status().isNotFound());
    mvc.perform(get(PATH).header("Authorization", token)).andExpect(status().isForbidden());
    mvc.perform(get(PATH).header("Authorization", token))
        .andExpect(status().isServiceUnavailable());
    when(values.get(AccountAccessKey.forUser(UUID.fromString(OWNER))))
        .thenThrow(new RedisConnectionFailureException("offline"));
    mvc.perform(get(PATH).header("Authorization", bearer(OWNER, 120))).andExpect(status().isOk());
  }

  private static MockHttpServletRequestBuilder access(String type, String scope, String id) {
    return get("/internal/v1/projects/71c46a95-e328-47a5-92e7-a9018e5a5de6/access")
        .header("X-Principal-Type", type)
        .header("X-Principal-Id", id)
        .header("X-Access-Scope", scope);
  }

  @Test
  void onlyDataMayCheckProjectScopeAndOwner() throws Exception {
    String key = UUID.randomUUID().toString();
    String data = "Bearer test-data";
    mvc.perform(access("API_KEY", "READ", key)).andExpect(status().isUnauthorized());
    mvc.perform(access("API_KEY", "READ", key).header("Authorization", bearer(OWNER, 120)))
        .andExpect(status().isUnauthorized());
    mvc.perform(access("API_KEY", "READ", key).header("Authorization", data))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.allowed").value(true));
    mvc.perform(access("USER", "MANAGE", OWNER).header("Authorization", data))
        .andExpect(status().isOk());
    mvc.perform(access("USER", "READ", key).header("Authorization", data))
        .andExpect(status().isForbidden());
    mvc.perform(access("API_KEY", "MANAGE", key).header("Authorization", data))
        .andExpect(status().isForbidden());
    when(values.get(AccountAccessKey.forUser(UUID.fromString(OWNER))))
        .thenReturn("WITHDRAWING", "ACTIVE");
    mvc.perform(access("API_KEY", "READ", key).header("Authorization", data))
        .andExpect(status().isForbidden());
    db.sql("UPDATE project SET status='DELETING' WHERE owner_id=?")
        .param(UUID.fromString(OWNER))
        .update();
    mvc.perform(access("API_KEY", "READ", key).header("Authorization", data))
        .andExpect(status().isForbidden());
  }
}
