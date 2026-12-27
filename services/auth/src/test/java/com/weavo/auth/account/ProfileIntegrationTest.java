package com.weavo.auth.account;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

import com.weavo.auth.session.infrastructure.TokenIssuer;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = "weavo.auth.allowed-origins=https://web.example.org")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Transactional
class ProfileIntegrationTest {
  private static final String ME = "/auth/v1/me";
  private static final String WEB = "https://web.example.org";
  private final UUID user = UUID.randomUUID();
  private String bearer;

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired JdbcClient db;
  @Autowired TokenIssuer issuer;

  @BeforeEach
  void setUp() {
    createAccount(user);
    bearer = "Bearer " + issuer.issue(user, Instant.now());
  }

  @Test
  void readAndRenameRequireAValidAccessToken() throws Exception {
    assertEquals(401, perform(get(ME)).getStatus());
    assertEquals(401, perform(patch(ME)).getStatus());
    var expired = "Bearer " + issuer.issue(user, Instant.now().minusSeconds(86400));
    assertEquals(401, perform(get(ME).header("Authorization", expired)).getStatus());
    assertEquals(401, rename(expired, "{\"name\":\"new\"}").getStatus());
    assertEquals("original", storedName(user));
  }

  @ParameterizedTest
  @ValueSource(strings = {"WITHDRAWING", "DELETED"})
  void validAccessTokenCannotOverrideCurrentAccountStatus(String status) throws Exception {
    db.sql("UPDATE account SET account_status=? WHERE user_id=?").params(status, user).update();
    assertEquals(403, perform(get(ME).header("Authorization", bearer)).getStatus());
    assertEquals(403, rename(bearer, "{\"name\":\"new\"}").getStatus());
    assertEquals("original", storedName(user));
  }

  @Test
  void trimsBeforeCheckingLengthAndChangesOnlyTheTokenSubject() throws Exception {
    var other = UUID.randomUUID();
    createAccount(other);
    for (var name : List.of("가", "나".repeat(50))) {
      var response =
          perform(
              patch(ME)
                  .queryParam("user_id", other.toString())
                  .header("Authorization", bearer)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(json.writeValueAsBytes(Map.of("name", "  " + name + "  "))));
      assertEquals(200, response.getStatus());
      var profile = json.readTree(response.getContentAsByteArray());
      assertTrue(user.toString().equals(profile.path("user_id").stringValue()));
      assertTrue(name.equals(profile.path("name").stringValue()));
      assertEquals(name, storedName(user));
      assertEquals("original", storedName(other));
    }
  }

  @Test
  void invalidNamesLeaveTheExistingProfileIntact() throws Exception {
    var longName = json.writeValueAsString(Map.of("name", "가".repeat(51)));
    for (var body :
        List.of("{}", "{\"name\":null}", "{\"name\":123}", "{\"name\":\"   \"}", longName)) {
      var response = rename(bearer, body);
      assertEquals(422, response.getStatus());
      var error = json.readTree(response.getContentAsByteArray()).path("error");
      assertEquals("INVALID_NAME", error.path("code").stringValue());
      assertEquals("original", storedName(user));
    }
  }

  @Test
  void preflightAllowsAuthorizationOnlyForConfiguredWebOrigin() throws Exception {
    var allowed = preflight(WEB);
    assertEquals(2, allowed.getStatus() / 100);
    assertEquals(WEB, allowed.getHeader("Access-Control-Allow-Origin"));
    var headers = allowed.getHeader("Access-Control-Allow-Headers").toLowerCase(Locale.ROOT);
    assertTrue(headers.contains("authorization") && headers.contains("content-type"));
    assertEquals(403, preflight("https://other.example.org").getStatus());
  }

  private MockHttpServletResponse preflight(String origin) throws Exception {
    return perform(
        options(ME)
            .header("Origin", origin)
            .header("Access-Control-Request-Method", "PATCH")
            .header("Access-Control-Request-Headers", "Authorization, Content-Type"));
  }

  private MockHttpServletResponse rename(String authorization, String body) throws Exception {
    return perform(
        patch(ME)
            .header("Authorization", authorization)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  private MockHttpServletResponse perform(RequestBuilder request) throws Exception {
    return mvc.perform(request).andReturn().getResponse();
  }

  private void createAccount(UUID id) {
    db.sql(
            "INSERT INTO account (user_id,email,password_hash,display_name,account_status) VALUES (?,?,'unused','original','ACTIVE')")
        .params(id, id + "@example.org")
        .update();
  }

  private String storedName(UUID id) {
    return db.sql("SELECT display_name FROM account WHERE user_id=?")
        .param(id)
        .query(String.class)
        .single();
  }
}
