package com.weavo.auth.session;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.weavo.auth.account.application.AccountStatusService;
import com.weavo.http.AccountAccessKey;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = "weavo.auth.allowed-origins=https://web.example.org")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class LoginIntegrationTest {
  private final UUID user = UUID.randomUUID();
  private final String email = user + "@example.org";
  private final String legacyPassword = UUID.randomUUID().toString().substring(0, 8);

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired JdbcClient db;
  @Autowired PasswordEncoder passwords;
  @Autowired TransactionTemplate transactions;
  @Autowired AccountStatusService accounts;
  @Autowired StringRedisTemplate redis;

  @BeforeEach
  void createAccount() {
    db.sql(
            "INSERT INTO account (user_id, email, password_hash, display_name, account_status) VALUES (?, ?, ?, 'test', 'ACTIVE')")
        .params(user, email, passwords.encode(legacyPassword))
        .update();
  }

  @AfterEach
  void cleanUp() {
    db.sql("DELETE FROM refresh_session WHERE user_id=?").param(user).update();
    db.sql("DELETE FROM account WHERE user_id=?").param(user).update();
    redis.delete(AccountAccessKey.forUser(user));
  }

  @Test
  void existingPasswordCreatesDistinctSessionsWithOnlyRefreshHashesStored() throws Exception {
    var first = login(email, legacyPassword);
    var second = login(email, legacyPassword);
    String firstRefresh = verifySession(first);
    String secondRefresh = verifySession(second);
    assertFalse(firstRefresh.equals(secondRefresh));
    assertFalse(csrf(first).equals(csrf(second)));
    assertEquals(2, sessionCount());
  }

  @Test
  void credentialedCrossSiteLoginIsRestrictedToListedOrigins() throws Exception {
    var body = json.writeValueAsBytes(Map.of("email", email, "password", legacyPassword));
    var denied =
        mvc.perform(
                post("/auth/v1/login")
                    .header("Origin", "https://other.example.org")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body))
            .andReturn()
            .getResponse();
    assertEquals(403, denied.getStatus());
    assertFalse(denied.containsHeader("Set-Cookie"));
    assertEquals(0, sessionCount());

    String origin = "https://web.example.org";
    var allowed =
        mvc.perform(
                post("/auth/v1/login")
                    .header("Origin", origin)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body))
            .andReturn()
            .getResponse();
    verifySession(allowed);
    assertEquals(origin, allowed.getHeader("Access-Control-Allow-Origin"));
    assertEquals("true", allowed.getHeader("Access-Control-Allow-Credentials"));
    assertTrue(allowed.getHeader("Set-Cookie").contains("SameSite=None"));
    assertTrue(allowed.getHeader("Cache-Control").contains("no-store"));
  }

  @Test
  void wrongPasswordUnknownEmailAndInactiveAccountsFailWithoutCreatingSessions() throws Exception {
    assertRejected(login(email, legacyPassword + "x"));
    assertRejected(login(UUID.randomUUID() + "@example.org", legacyPassword));
    for (String state : List.of("WITHDRAWING", "DELETED")) {
      db.sql("UPDATE account SET account_status=? WHERE user_id=?").params(state, user).update();
      assertRejected(login(email, legacyPassword));
    }
  }

  @Test
  void loginWaitsForWithdrawalAndChecksStatusAfterTheCommit() throws Exception {
    try (var pool = Executors.newSingleThreadExecutor()) {
      var pending =
          transactions.execute(status -> {
            accounts.beginWithdrawal(user);
            var request = pool.submit(() -> login(email, legacyPassword));
            // 실제 로그인 쿼리가 이 트랜잭션의 잠금을 기다릴 때에만 탈퇴를 커밋한다.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (!db.sql(
                    "SELECT EXISTS (SELECT FROM pg_locks WHERE NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid)))")
                .query(Boolean.class)
                .single()) {
              assertFalse(request.isDone(), "로그인이 탈퇴 트랜잭션보다 먼저 끝났습니다.");
              assertTrue(System.nanoTime() < deadline, "로그인 쿼리 잠금 대기를 확인하지 못했습니다.");
              LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
            }
            return request;
          });
      assertRejected(pending.get(15, TimeUnit.SECONDS));
    }
  }

  private MockHttpServletResponse login(String address, String password) throws Exception {
    return mvc.perform(
            post("/auth/v1/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("email", address, "password", password))))
        .andReturn()
        .getResponse();
  }

  private void assertRejected(MockHttpServletResponse response) throws Exception {
    assertEquals(401, response.getStatus());
    assertFalse(response.containsHeader("Set-Cookie"));
    var body = json.readTree(response.getContentAsByteArray());
    assertTrue("INVALID_CREDENTIALS".equals(body.path("error").path("code").stringValue()));
    assertFalse(body.has("access_token") || body.has("csrf_token"));
    assertEquals(0, sessionCount());
  }

  private int sessionCount() {
    return db.sql("SELECT count(*) FROM refresh_session WHERE user_id=?")
        .param(user)
        .query(Integer.class)
        .single();
  }

  private String verifySession(MockHttpServletResponse response) throws Exception {
    assertEquals(200, response.getStatus());
    var cookie = response.getCookie("weavo_refresh");
    assertNotNull(cookie);
    assertEquals("/auth/v1", cookie.getPath());
    assertTrue(cookie.getSecure() && cookie.isHttpOnly());
    String refresh = cookie.getValue();
    assertFalse(refresh.isBlank() || response.getContentAsString().contains(refresh));
    String hash =
        HexFormat.of()
            .formatHex(MessageDigest.getInstance("SHA-256").digest(refresh.getBytes(UTF_8)));
    assertEquals(
        1,
        db.sql(
                "SELECT count(*) FROM refresh_session WHERE user_id=? AND token_hash=? AND expires_at > now() AND revoked_at IS NULL")
            .params(user, hash)
            .query(Integer.class)
            .single());
    return refresh;
  }

  private String csrf(MockHttpServletResponse response) throws Exception {
    var token = json.readTree(response.getContentAsByteArray()).path("csrf_token");
    assertTrue(token.isString() && !token.stringValue().isBlank());
    return token.stringValue();
  }
}
