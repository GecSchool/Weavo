package com.weavo.auth.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.weavo.auth.session.domain.RefreshToken;
import com.weavo.auth.session.infrastructure.TokenIssuer;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = "weavo.auth.allowed-origins=https://web.example.org")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class RefreshIntegrationTest {
  private static final String WEB = "https://web.example.org";
  private static final String READ = "/auth/v1/csrf";
  private static final String REFRESH = "/auth/v1/refresh";
  private static final String LOGOUT = "/auth/v1/logout";
  private static final String COOKIE = "weavo_refresh";
  private final UUID user = UUID.randomUUID();
  private final String email = user + "@example.org";
  private final String password = UUID.randomUUID().toString();
  private String original;
  private String csrf;

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired JdbcClient db;
  @Autowired PasswordEncoder passwords;
  @MockitoSpyBean TokenIssuer issuer;

  @BeforeEach
  void login() throws Exception {
    db.sql(
            "INSERT INTO account (user_id,email,password_hash,display_name,account_status) VALUES (?,?,?,'test','ACTIVE')")
        .params(user, email, passwords.encode(password))
        .update();
    var response = signIn();
    original = response.getCookie(COOKIE).getValue();
    csrf = csrfValue(response);
  }

  private MockHttpServletResponse signIn() throws Exception {
    var response =
        perform(
            post("/auth/v1/login")
                .header("Origin", WEB)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("email", email, "password", password))));
    assertEquals(200, response.getStatus());
    return response;
  }

  @AfterEach
  void cleanUp() {
    db.sql("DELETE FROM refresh_session WHERE user_id=?").param(user).update();
    db.sql("DELETE FROM account WHERE user_id=?").param(user).update();
  }

  @Test
  void csrfReadRequiresAnAllowedOriginOrSameOriginBrowserRequest() throws Exception {
    assertDenied(perform(get(READ).cookie(cookie())), 403);
    assertDenied(
        perform(get(READ).cookie(cookie()).header("Origin", "https://other.example.org")), 403);
    var same = perform(get(READ).cookie(cookie()).header("Sec-Fetch-Site", "same-origin"));
    assertEquals(200, same.getStatus());
    assertTrue(csrf.equals(csrfValue(same)));
    var allowed = perform(get(READ).cookie(cookie()).header("Origin", WEB));
    assertEquals(200, allowed.getStatus());
    assertTrue(csrf.equals(csrfValue(allowed)));
    assertTrue(allowed.getHeader("Cache-Control").contains("no-store"));
    assertFalse(allowed.containsHeader("Set-Cookie"));
    assertEquals(WEB, allowed.getHeader("Access-Control-Allow-Origin"));
    assertEquals("true", allowed.getHeader("Access-Control-Allow-Credentials"));
  }

  @Test
  void refreshAllowsCredentialedPreflightButRejectsMismatchedCsrfWithoutRotating()
      throws Exception {
    var preflight =
        perform(
            options(REFRESH)
                .header("Origin", WEB)
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "X-CSRF-Token"));
    assertTrue(preflight.getStatus() / 100 == 2);
    assertEquals(WEB, preflight.getHeader("Access-Control-Allow-Origin"));
    assertEquals("true", preflight.getHeader("Access-Control-Allow-Credentials"));
    assertTrue(
        preflight
            .getHeader("Access-Control-Allow-Headers")
            .toLowerCase(Locale.ROOT)
            .contains("x-csrf-token"));
    String mismatched = (csrf.startsWith("x") ? "y" : "x") + csrf.substring(1);
    assertDenied(refresh(mismatched), 403);
    var next = refresh(csrf);
    assertEquals(200, next.getStatus());
    assertEquals(WEB, next.getHeader("Access-Control-Allow-Origin"));
    assertTrue(next.getHeader("Set-Cookie").contains("SameSite=None"));
    assertFalse(csrf.equals(csrfValue(next)));
  }

  @ParameterizedTest
  @ValueSource(strings = {"EXPIRED", "REVOKED", "WITHDRAWING", "DELETED"})
  void unusableSessionsDenyReadAndRefresh(String reason) throws Exception {
    switch (reason) {
      case "EXPIRED" ->
          db.sql("UPDATE refresh_session SET expires_at=now() WHERE user_id=?")
              .param(user)
              .update();
      case "REVOKED" ->
          db.sql("UPDATE refresh_session SET revoked_at=now() WHERE user_id=?")
              .param(user)
              .update();
      default ->
          db.sql("UPDATE account SET account_status=? WHERE user_id=?")
              .params(reason, user)
              .update();
    }
    assertDenied(perform(get(READ).cookie(cookie()).header("Origin", WEB)), 401);
    assertDenied(refresh(csrf), 401);
  }

  @Test
  void missingOrMalformedCookieCannotRestoreOrRotate() throws Exception {
    assertDenied(perform(get(READ).header("Origin", WEB)), 401);
    assertDenied(perform(post(REFRESH).header("Origin", WEB).header("X-CSRF-Token", csrf)), 401);
    var malformed = new Cookie(COOKIE, "invalid");
    assertDenied(perform(get(READ).cookie(malformed).header("Origin", WEB)), 401);
    assertDenied(
        perform(post(REFRESH).cookie(malformed).header("Origin", WEB).header("X-CSRF-Token", csrf)),
        401);
  }

  @Test
  void signingFailureRollsBackRevocationAndAllowsRetry() throws Exception {
    doThrow(new TokenIssuer.Unavailable()).doCallRealMethod().when(issuer).issue(eq(user), any());
    assertDenied(refresh(csrf), 503);
    var restored = perform(get(READ).cookie(cookie()).header("Origin", WEB));
    assertEquals(200, restored.getStatus());
    assertTrue(csrf.equals(csrfValue(restored)));
    assertEquals(200, refresh(csrf).getStatus());
  }

  @Test
  void simultaneousRefreshRequestsCreateExactlyOneActiveSession() throws Exception {
    var start = new CyclicBarrier(2);
    Callable<MockHttpServletResponse> rotate =
        () -> {
          start.await(10, TimeUnit.SECONDS);
          return refresh(csrf);
        };
    try (var pool = Executors.newFixedThreadPool(2)) {
      var first = pool.submit(rotate);
      var second = pool.submit(rotate);
      var responses = List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS));
      assertEquals(
          List.of(200, 401),
          responses.stream().map(MockHttpServletResponse::getStatus).sorted().toList());
      for (var response : responses) {
        if (response.getStatus() == 401) assertDenied(response, 401);
        else {
          var replacement = response.getCookie(COOKIE);
          assertNotNull(replacement);
          assertFalse(original.equals(replacement.getValue()));
        }
      }
    }
    assertEquals(
        1,
        db.sql(
                "SELECT count(*) FROM refresh_session WHERE user_id=? AND revoked_at IS NULL AND expires_at>now()")
            .param(user)
            .query(Integer.class)
            .single());
    assertDenied(perform(get(READ).cookie(cookie()).header("Origin", WEB)), 401);
  }

  @Test
  void deniedLogoutLeavesTheSessionUsable() throws Exception {
    assertDenied(perform(post(LOGOUT).header("Origin", WEB).header("X-CSRF-Token", csrf)), 401);
    var unknown = new RefreshToken();
    assertDenied(
        perform(
            post(LOGOUT)
                .header("Origin", WEB)
                .cookie(new Cookie(COOKIE, unknown.cookieValue()))
                .header("X-CSRF-Token", unknown.csrf())),
        401);
    assertDenied(perform(post(LOGOUT).cookie(cookie()).header("Origin", WEB)), 403);
    assertDenied(logout(csrf + "x"), 403);
    assertDenied(
        perform(
            post(LOGOUT)
                .cookie(cookie())
                .header("Origin", "https://other.example.org")
                .header("X-CSRF-Token", csrf)),
        403);
    assertEquals(200, refresh(csrf).getStatus());
  }

  @Test
  void logoutIsIdempotentAndOnlyRevokesTheMatchingSession() throws Exception {
    var second = signIn();
    String otherCsrf = csrfValue(second);
    assertDenied(logout(otherCsrf), 403);
    var response = logout(csrf);
    assertEquals(204, response.getStatus());
    assertEquals(0, response.getContentAsByteArray().length);
    var cleared = response.getCookie(COOKIE);
    assertNotNull(cleared);
    assertEquals(0, cleared.getMaxAge());
    assertEquals("/auth/v1", cleared.getPath());
    assertTrue(cleared.isHttpOnly() && cleared.getSecure());
    assertTrue(response.getHeader("Set-Cookie").contains("SameSite=None"));
    assertDenied(logout(otherCsrf), 403);
    var replay = logout(csrf);
    assertEquals(204, replay.getStatus());
    assertEquals(0, replay.getContentAsByteArray().length);
    assertDenied(perform(get(READ).cookie(cookie()).header("Origin", WEB)), 401);
    assertDenied(refresh(csrf), 401);
    var renewed =
        perform(
            post(REFRESH)
                .cookie(second.getCookie(COOKIE))
                .header("Origin", WEB)
                .header("X-CSRF-Token", otherCsrf));
    assertEquals(200, renewed.getStatus());
  }

  private MockHttpServletResponse logout(String submitted) throws Exception {
    return perform(
        post(LOGOUT).cookie(cookie()).header("Origin", WEB).header("X-CSRF-Token", submitted));
  }

  private Cookie cookie() {
    return new Cookie(COOKIE, original);
  }

  private String csrfValue(MockHttpServletResponse response) throws Exception {
    var value = json.readTree(response.getContentAsByteArray()).path("csrf_token");
    assertTrue(value.isString() && !value.stringValue().isBlank());
    return value.stringValue();
  }

  private MockHttpServletResponse refresh(String submitted) throws Exception {
    return perform(
        post(REFRESH).cookie(cookie()).header("Origin", WEB).header("X-CSRF-Token", submitted));
  }

  private MockHttpServletResponse perform(RequestBuilder request) throws Exception {
    return mvc.perform(request).andReturn().getResponse();
  }

  private void assertDenied(MockHttpServletResponse response, int status) throws Exception {
    assertEquals(status, response.getStatus());
    assertFalse(response.containsHeader("Set-Cookie"));
    assertFalse(response.getContentAsString().contains("_token"));
  }
}
