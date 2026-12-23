package com.weavo.auth.verification.domain;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockingDetails;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.SignedJWT;
import com.weavo.auth.session.infrastructure.RefreshSessionRepository;
import com.weavo.auth.verification.application.VerificationService;
import com.weavo.auth.verification.infrastructure.MailClient;
import com.weavo.auth.verification.infrastructure.VerificationStore;
import com.weavo.auth.withdrawal.infrastructure.ControlCleanupClient;
import com.weavo.http.AccountAccessKey;
import com.weavo.testing.FlowSuite;
import jakarta.servlet.http.Cookie;
import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class AuthFlowTest {
  private static final String CONTROL_TOKEN = UUID.randomUUID().toString();

  @DynamicPropertySource
  static void controlIdentity(DynamicPropertyRegistry registry) {
    registry.add("weavo.control.token", () -> CONTROL_TOKEN);
  }

  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper json;
  @Autowired private VerificationService service;
  @Autowired private StringRedisTemplate redis;
  @Autowired private JdbcClient db;
  @Autowired private PasswordEncoder passwords;
  @MockitoSpyBean private RefreshSessionRepository sessions;
  @MockitoBean private MailClient mail;
  @MockitoBean private ControlCleanupClient control;

  @TestFactory
  List<DynamicTest> contractFlows() throws Exception {
    return FlowSuite.tests(
        "auth",
        Map.of(
            "verification",
            this::verification,
            "auth-signup",
            this::signup,
            "reset",
            this::reset,
            "auth-login",
            this::login,
            "session",
            this::login,
            "auth-me",
            this::login,
            "withdraw",
            this::login,
            "codeWindow",
            input -> {
              var created = Instant.parse("2026-01-01T00:00:00Z");
              var window = new VerificationWindow(created, input.path("failures").intValue());
              return Map.of(
                  "allowed",
                  window.allowsAttemptAt(created.plusSeconds(input.path("ageSeconds").intValue())),
                  "proofSeconds",
                  VerificationWindow.PROOF_TTL.toSeconds());
            }));
  }

  private List<String> issueCodes(String email) {
    service.issue(email);
    return deliveredCodes(email, "sendSignupCode");
  }

  private List<String> deliveredCodes(String email, String method) {
    var codes =
        mockingDetails(mail).getInvocations().stream()
            .filter(call -> call.getMethod().getName().equals(method))
            .filter(call -> email.equals(call.getArgument(0)))
            .map(call -> call.getArgument(1, String.class))
            .toList();
    assertEquals(1, codes.size());
    assertTrue(codes.getFirst().matches("[0-9]{6}"));
    return codes;
  }

  private Map<String, Object> verification(JsonNode input) {
    assertEquals("signup", input.path("purpose").stringValue());
    String email = UUID.randomUUID() + "@example.org";
    String key = VerificationStore.signupKey(email);
    try {
      long started = System.nanoTime();
      var codes = issueCodes(email);
      String code = codes.getFirst();
      if (!input.has("validCode")) {
        long remaining = redis.getExpire(key, TimeUnit.MILLISECONDS);
        // Redis 남은 시간에는 이미 발송과 조회 시간이 빠져 있다.
        long elapsed = Math.ceilDiv(System.nanoTime() - started, 1_000_000L);
        long lifetime = VerificationWindow.CODE_TTL.toMillis();
        assertTrue(remaining > 0 && remaining <= lifetime);
        assertTrue(lifetime - remaining <= elapsed + 1, "발급부터 조회까지의 시간보다 TTL이 더 줄었습니다.");
        return Map.of(
            "digits", code.length(),
            "ttlSeconds", VerificationWindow.CODE_TTL.toSeconds(),
            "mailCalls", codes.size());
      }

      assertTrue(input.path("validCode").booleanValue());
      String proof = service.confirm(email, code);
      boolean reusable;
      try {
        service.confirm(email, code);
        reusable = true;
      } catch (VerificationService.InvalidCode rejected) {
        reusable = false;
      }
      return Map.of("proofIssued", proof != null && !proof.isBlank(), "codeReusable", reusable);
    } finally {
      redis.delete(List.of(key, key + ":cooldown"));
    }
  }

  private Map<String, Object> signup(JsonNode input) throws Exception {
    String email = UUID.randomUUID() + "@example.org";
    String key = VerificationStore.signupKey(email);
    try {
      String proof = service.confirm(email, issueCodes(email).getFirst());
      boolean invalid =
          input.has("invalidNewPassword") && input.path("invalidNewPassword").booleanValue();
      boolean changed = false;
      if (invalid) {
        var rejection = submit(email, proof, "short");
        assertEquals(422, rejection.getStatus());
        var error = json.readTree(rejection.getContentAsByteArray()).path("error");
        assertTrue("INVALID_PASSWORD".equals(error.path("code").stringValue()));
        changed = accounts(email) != 0;
      } else {
        assertEquals("signup", input.path("proof").stringValue());
      }

      String password = "A1!" + UUID.randomUUID();
      var first = submit(email, proof, password);
      assertEquals(201, first.getStatus());
      assertEquals(1, accounts(email));
      var userId =
          db.sql("SELECT user_id FROM account WHERE email = ?")
              .param(email)
              .query(UUID.class)
              .single();
      var body = json.readTree(first.getContentAsByteArray());
      assertTrue(userId.toString().equals(body.path("user_id").stringValue()));
      if (invalid) {
        return Map.of("proofConsumed", first.getStatus() != 201, "passwordChanged", changed);
      }

      int requests = input.path("requests").intValue();
      assertTrue(requests >= 2);
      boolean replayAccepted = false;
      for (int i = 1; i < requests; i++) {
        int status = submit(email, proof, password).getStatus();
        assertTrue(status / 100 == 2 || status / 100 == 4);
        replayAccepted |= status / 100 == 2;
      }
      return Map.of(
          "firstHttp", first.getStatus(),
          "accounts", accounts(email),
          "secondAccepted", replayAccepted);
    } finally {
      redis.delete(List.of(key, key + ":cooldown"));
      db.sql("DELETE FROM account WHERE email = ?").param(email).update();
    }
  }

  private Map<String, Object> reset(JsonNode input) throws Exception {
    UUID user = UUID.randomUUID();
    String email = user + "@example.org";
    String original = "A1!" + UUID.randomUUID();
    String next = "B2!" + UUID.randomUUID();
    String before = passwords.encode(original);
    db.sql(
            "INSERT INTO account (user_id,email,password_hash,display_name,account_status) VALUES (?,?,?,'test','ACTIVE')")
        .params(user, email, before)
        .update();
    try {
      if (input.has("accounts")) {
        assertTrue(input.path("accounts").get(0).booleanValue());
        assertTrue(!input.path("accounts").get(1).booleanValue());
        return resetPrivacy(email);
      }
      if (input.has("proof")) {
        assertEquals("signup", input.path("proof").stringValue());
        String signupProof = service.confirm(email, issueCodes(email).getFirst());
        assertInvalidProof(changePassword(email, signupProof, next));
        return Map.of("passwordChanged", !before.equals(passwordHash(user)));
      }

      assertEquals(202, requestReset(email).getStatus());
      String code = deliveredCodes(email, "sendResetCode").getFirst();
      var confirmation =
          postJson(
              "/auth/v1/password-reset-requests/confirm", Map.of("email", email, "code", code));
      assertEquals(200, confirmation.getStatus());
      var token = json.readTree(confirmation.getContentAsByteArray()).path("reset_token");
      assertTrue(token.isString() && !token.stringValue().isBlank());
      String proof = token.stringValue();
      if (input.has("invalidNewPassword") && input.path("invalidNewPassword").booleanValue()) {
        // 동일 시나리오에서 가입·초기화 양쪽 모두 입력 오류 후 증명을 유지해야 한다.
        assertEquals(Map.of("proofConsumed", false, "passwordChanged", false), signup(input));
        var rejected = changePassword(email, proof, "short");
        assertEquals(422, rejected.getStatus());
        var error = json.readTree(rejected.getContentAsByteArray()).path("error");
        assertEquals("INVALID_PASSWORD", error.path("code").stringValue());
        boolean changed = !before.equals(passwordHash(user));
        var corrected = changePassword(email, proof, next);
        assertEquals(204, corrected.getStatus());
        assertTrue(passwords.matches(next, passwordHash(user)));
        return Map.of("proofConsumed", corrected.getStatus() != 204, "passwordChanged", changed);
      }

      boolean dbFailure =
          input.has("dbFailureAfterConsume") && input.path("dbFailureAfterConsume").booleanValue();
      if (!dbFailure) assertTrue(input.path("validResetProof").booleanValue());
      int count = dbFailure ? 1 : input.path("sessions").intValue();
      var logins = new ArrayList<MockHttpServletResponse>();
      for (int i = 0; i < count; i++) {
        var login = signIn(email, original);
        assertEquals(200, login.getStatus());
        logins.add(login);
      }
      assertEquals(count, activeSessions(user));
      if (dbFailure) {
        failResetAfterWrite(user, before, email, proof, next);
        assertEquals(count, activeSessions(user));
      } else {
        var response = changePassword(email, proof, next);
        assertEquals(204, response.getStatus());
        assertEquals(0, response.getContentAsByteArray().length);
      }
      var replay = changePassword(email, proof, original);
      assertInvalidProof(replay);
      boolean reusable = replay.getStatus() / 100 == 2;
      boolean changed = !before.equals(passwordHash(user));
      if (dbFailure) return Map.of("proofReusable", reusable, "passwordChanged", changed);

      int remaining = activeSessions(user);
      for (var login : logins) {
        var body = json.readTree(login.getContentAsByteArray());
        assertTrue(validAccessToken(body.path("access_token"), user));
        var profile = readProfile("Bearer " + body.path("access_token").stringValue());
        assertEquals(user.toString(), profile.path("user_id").stringValue());
        var old = refresh(login.getCookie("weavo_refresh"), body.path("csrf_token").stringValue());
        assertEquals(401, old.getStatus());
      }
      assertEquals(401, signIn(email, original).getStatus());
      assertEquals(200, signIn(email, next).getStatus());
      return Map.of("sessions", remaining, "proofReusable", reusable, "passwordChanged", changed);
    } finally {
      String signup = VerificationStore.signupKey(email);
      String reset = VerificationStore.resetKey(email);
      redis.delete(List.of(signup, signup + ":cooldown", reset, reset + ":cooldown"));
      db.sql("DELETE FROM refresh_session WHERE user_id=?").param(user).update();
      db.sql("DELETE FROM account WHERE user_id=?").param(user).update();
    }
  }

  private Map<String, Object> resetPrivacy(String email) throws Exception {
    String absent = UUID.randomUUID() + "@example.org";
    String key = VerificationStore.resetKey(absent);
    try {
      var known = requestReset(email);
      var unknown = requestReset(absent);
      assertEquals(0, known.getContentAsByteArray().length);
      deliveredCodes(email, "sendResetCode");
      return Map.of(
          "http", List.of(known.getStatus(), unknown.getStatus()),
          "sameBody",
              Arrays.equals(known.getContentAsByteArray(), unknown.getContentAsByteArray()));
    } finally {
      redis.delete(List.of(key, key + ":cooldown"));
    }
  }

  private void failResetAfterWrite(
      UUID user, String before, String email, String proof, String next) throws Exception {
    // 실제 두 쓰기 직후에만 실패시켜 같은 트랜잭션으로 롤백되는지 확인한다.
    Mockito.doAnswer(
            call -> {
              call.callRealMethod();
              assertTrue(!before.equals(passwordHash(user)));
              assertEquals(0, activeSessions(user));
              throw new DataAccessResourceFailureException("simulated write failure");
            })
        .when(sessions)
        .revokeAll(user);
    try {
      var failed = changePassword(email, proof, next);
      assertEquals(503, failed.getStatus());
      Mockito.verify(sessions).revokeAll(user);
      var error = json.readTree(failed.getContentAsByteArray()).path("error");
      assertTrue(error.path("retryable").isBoolean() && !error.path("retryable").booleanValue());
    } finally {
      Mockito.reset(sessions);
    }
  }

  private String passwordHash(UUID user) {
    return db.sql("SELECT password_hash FROM account WHERE user_id=?")
        .param(user)
        .query(String.class)
        .single();
  }

  private int activeSessions(UUID user) {
    return db.sql("SELECT count(*) FROM refresh_session WHERE user_id=? AND revoked_at IS NULL")
        .param(user)
        .query(Integer.class)
        .single();
  }

  private MockHttpServletResponse requestReset(String email) throws Exception {
    var response = postJson("/auth/v1/password-reset-requests", Map.of("email", email));
    String key = VerificationStore.resetKey(email);
    await().until(() -> !redis.opsForHash().hasKey(key, "pending"));
    return response;
  }

  private MockHttpServletResponse changePassword(String email, String proof, String password)
      throws Exception {
    return postJson(
        "/auth/v1/password-resets",
        Map.of("email", email, "reset_token", proof, "new_password", password));
  }

  private void assertInvalidProof(MockHttpServletResponse response) {
    assertEquals(400, response.getStatus());
    var error = json.readTree(response.getContentAsByteArray()).path("error");
    assertEquals("INVALID_RESET_TOKEN", error.path("code").stringValue());
  }

  private Map<String, Object> login(JsonNode input) throws Exception {
    boolean withdrawal = input.has("control") || input.has("callbacks");
    if (!withdrawal && !input.has("operation") && !input.has("name")) {
      assertTrue(input.path("active").booleanValue() && input.path("validPassword").booleanValue());
    }
    String email = UUID.randomUUID() + "@example.org";
    String key = VerificationStore.signupKey(email);
    try {
      String password = "A1!" + UUID.randomUUID();
      String proof = service.confirm(email, issueCodes(email).getFirst());
      var signup = submit(email, proof, password);
      assertEquals(201, signup.getStatus());
      UUID user =
          UUID.fromString(
              json.readTree(signup.getContentAsByteArray()).path("user_id").stringValue());

      var response = signIn(email, password);
      var body = json.readTree(response.getContentAsByteArray());
      if (withdrawal) {
        assertEquals(200, response.getStatus());
        return withdraw(input, user, body.path("access_token").stringValue());
      }
      if (input.has("name")) {
        assertEquals(200, response.getStatus());
        return profile(
            input.path("name").stringValue(), user, email, body.path("access_token").stringValue());
      }
      var csrf = body.path("csrf_token");
      var cookie = response.getCookie("weavo_refresh");
      if (input.has("operation")) {
        assertEquals(200, response.getStatus());
        assertTrue(cookie != null && csrf.isString() && !csrf.stringValue().isBlank());
        return session(input, user, cookie, body);
      }
      return Map.of(
          "http",
          response.getStatus(),
          "jwt",
          validAccessToken(body.path("access_token"), user),
          "csrf",
          csrf.isString() && !csrf.stringValue().isBlank(),
          "refreshCookie",
          cookie != null
              && cookie.getSecure()
              && cookie.isHttpOnly()
              && !cookie.getValue().isBlank());
    } finally {
      redis.delete(List.of(key, key + ":cooldown"));
      db.sql(
              "DELETE FROM refresh_session WHERE user_id IN (SELECT user_id FROM account WHERE email = ?)")
          .param(email)
          .update();
      db.sql("DELETE FROM account WHERE email = ?").param(email).update();
    }
  }

  private Map<String, Object> withdraw(JsonNode input, UUID user, String token) throws Exception {
    UUID job = UUID.randomUUID();
    var key = AccountAccessKey.forUser(user);
    var blocked = new AtomicBoolean();
    try {
      assertEquals(1, activeSessions(user));
      redis.opsForValue().set(key, "ACTIVE", Duration.ofSeconds(60));
      Mockito.when(control.request(user))
          .thenAnswer(call -> {
            // Control 호출 전에 차단과 재시도 기록이 이미 커밋되어야 한다.
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            String state =
                db.sql(
                        """
                        SELECT a.account_status FROM account a JOIN account_cleanup c ON c.owner_id=a.user_id
                        WHERE a.user_id=? AND c.cleanup_job_id IS NULL
                        """)
                    .param(user)
                    .query(String.class)
                    .single();
            assertEquals(0, activeSessions(user));
            blocked.set(
                "WITHDRAWING".equals(state) && "WITHDRAWING".equals(redis.opsForValue().get(key)));
            return job;
          });

      var accepted =
          mvc.perform(delete("/auth/v1/me").header("Authorization", "Bearer " + token))
              .andReturn()
              .getResponse();
      Mockito.verify(control).request(user);
      assertEquals(202, accepted.getStatus());
      var body = json.readTree(accepted.getContentAsByteArray());
      assertEquals("ACCEPTED", body.path("status").stringValue());
      assertEquals(job.toString(), body.path("job_id").stringValue());
      if (input.has("control")) {
        assertEquals(202, input.path("control").intValue());
        return Map.of(
            "http",
            accepted.getStatus(),
            "blockedBeforeRequest",
            blocked.get(),
            "refreshSessions",
            activeSessions(user),
            "deleted",
            !accountExists(user));
      }

      assertTrue(blocked.get());
      assertTrue(accountExists(user));
      return completeWithdrawal(user, job, input.path("callbacks").intValue());
    } finally {
      db.sql("DELETE FROM account_cleanup WHERE owner_id=?").param(user).update();
      redis.delete(key);
    }
  }

  private boolean accountExists(UUID user) {
    return db.sql("SELECT EXISTS(SELECT 1 FROM account WHERE user_id=?)")
        .param(user)
        .query(Boolean.class)
        .single();
  }

  private Map<String, Object> completeWithdrawal(UUID user, UUID job, int callbacks)
      throws Exception {
    assertTrue(callbacks >= 2);
    var notice =
        json.createObjectNode()
            .put("owner_id", user.toString())
            .put("status", "SUCCEEDED")
            .putNull("error");
    int erased = 0;
    for (int i = 0; i < callbacks; i++) {
      boolean existed = accountExists(user);
      var response =
          mvc.perform(
                  post("/internal/v1/account-deletions/{job_id}/complete", job)
                      .header("Authorization", "Bearer " + CONTROL_TOKEN)
                      .contentType(MediaType.APPLICATION_JSON)
                      .content(json.writeValueAsBytes(notice)))
              .andReturn()
              .getResponse();
      assertEquals(204, response.getStatus());
      assertEquals(0, response.getContentAsByteArray().length);
      assertFalse(accountExists(user));
      if (existed) erased++;
      assertEquals(
          "SUCCEEDED",
          db.sql("SELECT status FROM account_cleanup WHERE owner_id=? AND cleanup_job_id=?")
              .params(user, job)
              .query(String.class)
              .single());
    }
    assertEquals(
        0,
        db.sql("SELECT count(*) FROM refresh_session WHERE user_id=?")
            .param(user)
            .query(Integer.class)
            .single());
    boolean active =
        db.sql("SELECT EXISTS(SELECT 1 FROM account WHERE user_id=? AND account_status='ACTIVE')")
            .param(user)
            .query(Boolean.class)
            .single();
    return Map.of("erased", erased, "active", active);
  }

  private Map<String, Object> profile(String name, UUID user, String email, String token)
      throws Exception {
    String bearer = "Bearer " + token;
    var before = readProfile(bearer);
    assertEquals(user.toString(), before.path("user_id").stringValue());
    assertEquals(email, before.path("email").stringValue());
    assertEquals(email.substring(0, email.indexOf('@')), before.path("name").stringValue());
    var response =
        mvc.perform(
                patch("/auth/v1/me")
                    .header("Authorization", bearer)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsBytes(Map.of("name", name))))
            .andReturn()
            .getResponse();
    assertEquals(200, response.getStatus());
    var updated = json.readTree(response.getContentAsByteArray());
    var after = readProfile(bearer);
    assertTrue(updated.equals(after));
    assertEquals(email, after.path("email").stringValue());
    return Map.of(
        "name", after.path("name").stringValue(),
        "ownerChanged", !before.path("user_id").equals(after.path("user_id")));
  }

  private JsonNode readProfile(String bearer) throws Exception {
    var response =
        mvc.perform(get("/auth/v1/me").header("Authorization", bearer)).andReturn().getResponse();
    assertEquals(200, response.getStatus());
    return json.readTree(response.getContentAsByteArray());
  }

  private Map<String, Object> session(JsonNode input, UUID user, Cookie cookie, JsonNode login)
      throws Exception {
    String csrf = readCsrf(cookie);
    boolean matches = csrf.equals(login.path("csrf_token").stringValue());
    if ("csrf".equals(input.path("operation").stringValue())) {
      assertTrue(input.path("validCookie").booleanValue());
      return Map.of("csrfReturned", matches);
    }

    assertTrue(matches);
    if ("logout".equals(input.path("operation").stringValue())) {
      assertTrue(input.path("csrf").booleanValue());
      var response =
          mvc.perform(
                  post("/auth/v1/logout")
                      .cookie(cookie)
                      .header("Origin", "http://localhost")
                      .header("X-CSRF-Token", csrf))
              .andReturn()
              .getResponse();
      assertEquals(0, response.getContentAsByteArray().length);
      assertTrue(validAccessToken(login.path("access_token"), user));
      var old = refresh(cookie, csrf);
      assertEquals(401, old.getStatus());
      return Map.of("http", response.getStatus(), "oldAccepted", old.getStatus() / 100 == 2);
    }

    assertEquals("refresh", input.path("operation").stringValue());
    if (input.has("csrf") && !input.path("csrf").booleanValue()) {
      var denied = refresh(cookie, null);
      assertEquals(403, denied.getStatus());
      boolean rotated = denied.containsHeader("Set-Cookie") || !csrf.equals(readCsrf(cookie));
      return Map.of("rotated", rotated, "accepted", denied.getStatus() / 100 == 2);
    }

    assertTrue(input.path("reuse").booleanValue());
    var response = refresh(cookie, csrf);
    assertEquals(200, response.getStatus());
    var next = response.getCookie("weavo_refresh");
    assertTrue(next != null && next.getSecure() && next.isHttpOnly());
    var body = json.readTree(response.getContentAsByteArray());
    assertTrue(validAccessToken(body.path("access_token"), user));
    assertTrue(!login.path("access_token").equals(body.path("access_token")));
    String nextCsrf = readCsrf(next);
    assertTrue(nextCsrf.equals(body.path("csrf_token").stringValue()));
    boolean rotated = !cookie.getValue().equals(next.getValue()) && !csrf.equals(nextCsrf);
    var replay = refresh(cookie, csrf);
    assertEquals(401, replay.getStatus());
    return Map.of("rotated", rotated, "oldAccepted", replay.getStatus() / 100 == 2);
  }

  private String readCsrf(Cookie cookie) throws Exception {
    var response =
        mvc.perform(get("/auth/v1/csrf").cookie(cookie).header("Origin", "http://localhost"))
            .andReturn()
            .getResponse();
    assertEquals(200, response.getStatus());
    assertTrue(response.getHeader("Cache-Control").contains("no-store"));
    var csrf = json.readTree(response.getContentAsByteArray()).path("csrf_token");
    assertTrue(csrf.isString() && !csrf.stringValue().isBlank());
    return csrf.stringValue();
  }

  private MockHttpServletResponse refresh(Cookie cookie, String csrf) throws Exception {
    var request = post("/auth/v1/refresh").cookie(cookie).header("Origin", "http://localhost");
    if (csrf != null) request.header("X-CSRF-Token", csrf);
    return mvc.perform(request).andReturn().getResponse();
  }

  private boolean validAccessToken(JsonNode accessToken, UUID user) throws Exception {
    if (!accessToken.isString() || accessToken.stringValue().isBlank()) return false;
    var keys = mvc.perform(get("/auth/v1/jwks")).andReturn().getResponse();
    assertEquals(200, keys.getStatus());
    try {
      var jwt = SignedJWT.parse(accessToken.stringValue());
      String kid = jwt.getHeader().getKeyID();
      if (kid == null
          || kid.isBlank()
          || !JWSAlgorithm.RS256.equals(jwt.getHeader().getAlgorithm())) return false;
      var key = JWKSet.parse(keys.getContentAsString()).getKeyByKeyId(kid);
      if (!(key instanceof RSAKey rsa) || rsa.isPrivate() || !jwt.verify(new RSASSAVerifier(rsa)))
        return false;
      var claims = jwt.getJWTClaimsSet();
      return user.toString().equals(claims.getSubject())
          && "weavo-auth".equals(claims.getIssuer())
          && claims.getAudience().contains("weavo-api")
          && claims.getExpirationTime() != null
          && claims.getExpirationTime().toInstant().isAfter(Instant.now());
    } catch (ParseException | JOSEException invalid) {
      return false;
    }
  }

  private MockHttpServletResponse submit(String email, String proof, String password)
      throws Exception {
    var body = Map.of("email", email, "password", password, "verification_token", proof);
    return postJson("/auth/v1/signup", body);
  }

  private MockHttpServletResponse signIn(String email, String password) throws Exception {
    return postJson("/auth/v1/login", Map.of("email", email, "password", password));
  }

  private MockHttpServletResponse postJson(String path, Map<String, String> body) throws Exception {
    return mvc.perform(
            post(path)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(body)))
        .andReturn()
        .getResponse();
  }

  private int accounts(String email) {
    return db.sql("SELECT count(*) FROM account WHERE email = ?")
        .param(email)
        .query(Integer.class)
        .single();
  }
}
