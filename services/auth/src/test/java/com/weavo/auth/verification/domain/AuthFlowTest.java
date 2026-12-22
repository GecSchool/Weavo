package com.weavo.auth.verification.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockingDetails;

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
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;

@SpringBootTest
class AuthFlowTest {
  @MockitoBean private MailClient mail;

  @TestFactory
  List<DynamicTest> contractFlows(
      @Autowired VerificationService service, @Autowired StringRedisTemplate redis)
      throws Exception {
    return FlowSuite.tests(
        "auth",
        Map.of(
            "verification",
            input -> verification(input, service, redis),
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

  private Map<String, Object> verification(
      JsonNode input, VerificationService service, StringRedisTemplate redis) {
    assertEquals("signup", input.path("purpose").stringValue());
    String email = UUID.randomUUID() + "@example.org";
    String key = VerificationStore.signupKey(email);
    try {
      service.issue(email);
      var calls =
          mockingDetails(mail).getInvocations().stream()
              .filter(call -> call.getMethod().getName().equals("sendSignupCode"))
              .filter(call -> email.equals(call.getArgument(0)))
              .toList();
      assertEquals(1, calls.size());
      String code = calls.getFirst().getArgument(1);
      assertTrue(code.matches("[0-9]{6}"));
      if (!input.has("validCode")) {
        long ttl = redis.getExpire(key, TimeUnit.MILLISECONDS);
        return Map.of(
            "digits", code.length(),
            "ttlSeconds", Math.ceilDiv(ttl, 1000L),
            "mailCalls", calls.size());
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
      redis.delete(key);
    }
  }
}
