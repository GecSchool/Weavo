package com.weavo.auth.verification.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockingDetails;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.weavo.auth.verification.application.VerificationService;
import com.weavo.auth.verification.infrastructure.MailClient;
import com.weavo.auth.verification.infrastructure.VerificationStore;
import com.weavo.testing.FlowSuite;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class AuthFlowTest {
  @Autowired private MockMvc mvc;
  @Autowired private ObjectMapper json;
  @Autowired private VerificationService service;
  @Autowired private StringRedisTemplate redis;
  @Autowired private JdbcClient db;
  @MockitoBean private MailClient mail;

  @TestFactory
  List<DynamicTest> contractFlows() throws Exception {
    return FlowSuite.tests(
        "auth",
        Map.of(
            "verification",
            this::verification,
            "auth-signup",
            this::signup,
            "auth-password-invalid",
            this::signup,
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
    var codes =
        mockingDetails(mail).getInvocations().stream()
            .filter(call -> call.getMethod().getName().equals("sendSignupCode"))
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
      var codes = issueCodes(email);
      String code = codes.getFirst();
      if (!input.has("validCode")) {
        long ttl = redis.getExpire(key, TimeUnit.MILLISECONDS);
        return Map.of(
            "digits", code.length(),
            "ttlSeconds", Math.ceilDiv(ttl, 1000L),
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

  private MockHttpServletResponse submit(String email, String proof, String password)
      throws Exception {
    var body = Map.of("email", email, "password", password, "verification_token", proof);
    return mvc.perform(
            post("/auth/v1/signup")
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
