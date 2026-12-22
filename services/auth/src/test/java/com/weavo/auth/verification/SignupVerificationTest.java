package com.weavo.auth.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.weavo.auth.verification.application.VerificationService;
import com.weavo.auth.verification.infrastructure.MailClient;
import com.weavo.auth.verification.infrastructure.VerificationStore;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.mail.MailSendException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class SignupVerificationTest {
  private static final String ISSUE = "/auth/v1/email-verifications";
  private static final String CONFIRM = ISSUE + "/confirm";
  private final String email = UUID.randomUUID() + "@example.org";
  private final String key = VerificationStore.signupKey(email);
  private final AtomicReference<String> delivered = new AtomicReference<>();

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired VerificationService service;
  @Autowired StringRedisTemplate redis;
  @MockitoBean MailClient mail;

  @BeforeEach
  void captureDelivery() {
    doAnswer(
            call -> {
              delivered.set(call.getArgument(1));
              return null;
            })
        .when(mail)
        .sendSignupCode(eq(email), anyString());
  }

  @AfterEach
  void cleanUp() {
    redis.delete(List.of(key, key + ":cooldown"));
  }

  @Test
  void issuesConfirmsAndConsumesOnlyOnceForSameAddress() throws Exception {
    mvc.perform(
            post(ISSUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", email))))
        .andExpect(status().isAccepted())
        .andExpect(content().string(""));
    String code = delivered.get();
    assertTrue(code.matches("[0-9]{6}"));
    assertFalse(redis.opsForHash().values(key).contains(code));
    String body = json.writeValueAsString(Map.of("email", email, "code", code));
    var result =
        mvc.perform(post(CONFIRM).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isOk())
            .andExpect(
                header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
            .andReturn();
    String proof =
        json.readTree(result.getResponse().getContentAsByteArray())
            .path("verification_token")
            .stringValue();
    assertFalse(proof.isBlank());
    assertFalse(redis.opsForHash().values(key).contains(proof));
    assertTrue(redis.getExpire(key) > 590 && redis.getExpire(key) <= 600);
    mvc.perform(post(CONFIRM).contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error.code").value("INVALID_CODE"));
    assertFalse(service.consumeSignupProof("other-" + email, proof));
    assertFalse(service.consumeSignupProof(email, "wrong-proof"));
    assertTrue(service.consumeSignupProof(email, proof));
    assertFalse(service.consumeSignupProof(email, proof));
  }

  @Test
  void rejectsMalformedRequestsAndKeepsOtherRoutesClosed() throws Exception {
    mvc.perform(post(ISSUE).contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"bad\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
    for (String code : List.of("123456", "\"12345\"", "\"12345a\"", "null")) {
      mvc.perform(
              post(CONFIRM)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"email\":\"test@example.org\",\"code\":" + code + "}"))
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
    }
    mvc.perform(post("/auth/v1/signup").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isForbidden());
    verifyNoInteractions(mail);
  }

  @Test
  void failedMailDoesNotReportSuccessOrLeaveAnActiveCode() throws Exception {
    doAnswer(
            call -> {
              String pending = call.getArgument(1);
              assertThrows(
                  VerificationService.InvalidCode.class, () -> service.confirm(email, pending));
              throw new MailSendException("delivery failed");
            })
        .when(mail)
        .sendSignupCode(eq(email), anyString());
    mvc.perform(
            post(ISSUE)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("email", email))))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.error.retryable").value(true));
    assertFalse(redis.hasKey(key));
  }

  @Test
  void fiveMistakesInvalidateTheCodeWithoutExtendingItsLifetime() {
    service.issue(email);
    String code = delivered.get();
    String wrong = code.equals("000000") ? "000001" : "000000";
    redis.expire(key, Duration.ofSeconds(45));
    for (int i = 0; i < 4; i++) {
      assertThrows(VerificationService.InvalidCode.class, () -> service.confirm(email, wrong));
    }
    assertTrue(redis.getExpire(key) > 0 && redis.getExpire(key) <= 45);
    assertThrows(VerificationService.InvalidCode.class, () -> service.confirm(email, wrong));
    assertThrows(VerificationService.InvalidCode.class, () -> service.confirm(email, code));
    assertFalse(redis.hasKey(key));
  }

  @Test
  void resendRevokesProofAndMissingStateCannotConfirm() {
    service.issue(email);
    String proof = service.confirm(email, delivered.get());
    service.issue(email);
    assertFalse(service.consumeSignupProof(email, proof));
    redis.delete(key);
    assertThrows(
        VerificationService.InvalidCode.class, () -> service.confirm(email, delivered.get()));
  }

  @Test
  void lateFailureCannotRevokeANewerCode() {
    var store = new VerificationStore(redis, Duration.ZERO);
    assertTrue(store.issue(email, "old", "first"));
    assertTrue(store.issue(email, "new", "second"));
    assertFalse(store.finishDelivery(email, "old", false));
    assertTrue(store.finishDelivery(email, "new", true));
    assertFalse(store.confirm(email, "first", "proof"));
    assertTrue(store.confirm(email, "second", "proof"));
  }

  @Test
  void cooldownPreservesTheAcceptedCode() {
    var store = new VerificationStore(redis, Duration.ofMinutes(1));
    assertTrue(store.issue(email, "first", "old"));
    assertTrue(store.finishDelivery(email, "first", true));
    assertFalse(store.issue(email, "second", "new"));
    assertTrue(store.confirm(email, "old", "proof"));
  }

  @Test
  void concurrentConfirmAndConsumptionEachHaveOneWinner() throws Exception {
    service.issue(email);
    var proof = new AtomicReference<String>();
    assertSingleWinner(() -> {
      try {
        proof.set(service.confirm(email, delivered.get()));
        return true;
      } catch (VerificationService.InvalidCode invalid) {
        return false;
      }
    });
    assertSingleWinner(() -> service.consumeSignupProof(email, proof.get()));
  }

  private void assertSingleWinner(Callable<Boolean> operation) throws Exception {
    var barrier = new CyclicBarrier(2);
    Callable<Boolean> task =
        () -> {
          barrier.await(5, TimeUnit.SECONDS);
          return operation.call();
        };
    try (var pool = Executors.newFixedThreadPool(2)) {
      var first = pool.submit(task);
      var second = pool.submit(task);
      assertEquals(1, (first.get() ? 1 : 0) + (second.get() ? 1 : 0));
    }
  }
}
