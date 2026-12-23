package com.weavo.auth.verification;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.weavo.auth.verification.application.VerificationService;
import com.weavo.auth.verification.infrastructure.MailClient;
import com.weavo.auth.verification.infrastructure.VerificationStore;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import org.springframework.mail.MailSendException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class ResetVerificationTest {
  private final String email = UUID.randomUUID() + "@example.org";
  private final String key = VerificationStore.resetKey(email);
  private volatile String code;
  private volatile int deliveries;
  private volatile boolean failDelivery;

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired JdbcClient db;
  @Autowired VerificationService service;
  @Autowired StringRedisTemplate redis;
  @MockitoBean MailClient mail;

  @BeforeEach
  void captureDelivery() {
    doAnswer(
            call -> {
              deliveries++;
              code = call.getArgument(1);
              if (failDelivery) throw new MailSendException("delivery failed");
              return null;
            })
        .when(mail)
        .sendResetCode(anyString(), anyString());
  }

  @AfterEach
  void cleanUp() {
    db.sql("DELETE FROM account WHERE email=?").param(email).update();
    String signup = VerificationStore.signupKey(email);
    redis.delete(List.of(key, key + ":cooldown", signup, signup + ":cooldown"));
  }

  @Test
  void unknownAndInactiveAccountsReceiveTheSameResponseWithoutMail() throws Exception {
    requestReset();
    createAccount("WITHDRAWING");
    requestReset();
    assertEquals(0, deliveries);
  }

  @Test
  void deliveryFailureDoesNotDiscloseAccountOrLeaveAUsableCode() throws Exception {
    createAccount("ACTIVE");
    failDelivery = true;
    requestReset();
    assertEquals(2, deliveries);
    assertThrows(VerificationService.InvalidCode.class, () -> service.confirmReset(email, code));
    assertFalse(redis.hasKey(key));
  }

  @Test
  void fiveMistakesInvalidateTheResetCode() throws Exception {
    createAccount("ACTIVE");
    requestReset();
    assertTrue(code.matches("[0-9]{6}"));
    assertFalse(redis.opsForHash().values(key).contains(code));
    String wrong = code.equals("000000") ? "000001" : "000000";
    for (int i = 0; i < 5; i++) {
      assertThrows(VerificationService.InvalidCode.class, () -> service.confirmReset(email, wrong));
    }
    assertThrows(VerificationService.InvalidCode.class, () -> service.confirmReset(email, code));
    assertFalse(redis.hasKey(key));
  }

  @Test
  void resendRevokesTheOldProofAndResetProofCannotBeUsedForSignup() throws Exception {
    createAccount("ACTIVE");
    requestReset();
    String proof = service.confirmReset(email, code);
    assertFalse(redis.opsForHash().values(key).contains(proof));
    assertFalse(service.consumeSignupProof(email, proof));
    requestReset();
    assertRejected(proof);
    assertFalse(service.confirmReset(email, code).isBlank());
  }

  @Test
  void accountMustStillBeActiveWhenSubmittingProof() throws Exception {
    createAccount("ACTIVE");
    requestReset();
    String proof = service.confirmReset(email, code);
    db.sql("UPDATE account SET account_status='WITHDRAWING' WHERE email=?").param(email).update();
    assertRejected(proof);
  }

  @Test
  void proofStaysBoundToItsEmailUntilConsumed() throws Exception {
    createAccount("ACTIVE");
    requestReset();
    String proof = service.confirmReset(email, code);
    assertTrue(service.consumeResetProof("other@example.org", proof).isEmpty());
    assertTrue(service.consumeResetProof(email, proof).isPresent());
    assertTrue(service.consumeResetProof(email, proof).isEmpty());
  }

  @Test
  void proofIsNotTransferredWhenAnEmailIsRegisteredAgain() throws Exception {
    createAccount("ACTIVE");
    requestReset();
    String proof = service.confirmReset(email, code);
    db.sql("DELETE FROM account WHERE email=?").param(email).update();
    createAccount("ACTIVE");
    assertRejected(proof);
  }

  private void createAccount(String status) {
    db.sql(
            "INSERT INTO account (user_id,email,password_hash,display_name,account_status) VALUES (?,?,'unused','test',?)")
        .params(UUID.randomUUID(), email, status)
        .update();
  }

  private void requestReset() throws Exception {
    var response =
        mvc.perform(
                post("/auth/v1/password-reset-requests")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsBytes(Map.of("email", email))))
            .andReturn()
            .getResponse();
    assertEquals(202, response.getStatus());
    assertEquals(0, response.getContentAsByteArray().length);
    await().until(() -> !redis.opsForHash().hasKey(key, "pending"));
  }

  private void assertRejected(String proof) throws Exception {
    var body =
        Map.of("email", email, "reset_token", proof, "new_password", "A1!" + UUID.randomUUID());
    var response =
        mvc.perform(
                post("/auth/v1/password-resets")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsBytes(body)))
            .andReturn()
            .getResponse();
    assertEquals(400, response.getStatus());
    var error = json.readTree(response.getContentAsByteArray()).path("error");
    assertEquals("INVALID_RESET_TOKEN", error.path("code").stringValue());
    assertTrue(
        db.sql("SELECT password_hash='unused' FROM account WHERE email=?")
            .param(email)
            .query(Boolean.class)
            .single());
  }
}
