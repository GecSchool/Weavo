package com.weavo.auth.account;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;

import com.weavo.auth.account.application.AccountService;
import com.weavo.auth.verification.application.VerificationService;
import com.weavo.auth.verification.infrastructure.MailClient;
import com.weavo.auth.verification.infrastructure.VerificationStore;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
class SignupIntegrationTest {
  private final String name = UUID.randomUUID().toString();
  private final String email = name + "@example.org";
  private final String otherEmail = name + "@example.net";
  private final String password = "A!" + UUID.randomUUID();
  private String delivered;

  @Autowired AccountService accounts;
  @Autowired VerificationService verification;
  @Autowired PasswordEncoder encoder;
  @Autowired JdbcClient db;
  @Autowired StringRedisTemplate redis;
  @MockitoBean MailClient mail;

  @BeforeEach
  void captureDelivery() {
    doAnswer(
            call -> {
              delivered = call.getArgument(1);
              return null;
            })
        .when(mail)
        .sendSignupCode(eq(email), anyString());
  }

  @AfterEach
  void cleanUp() {
    String key = VerificationStore.signupKey(email);
    redis.delete(List.of(key, key + ":cooldown"));
    db.sql(
            "DELETE FROM refresh_session WHERE user_id IN"
                + " (SELECT user_id FROM account WHERE email IN (?, ?))")
        .params(email, otherEmail)
        .update();
    db.sql("DELETE FROM account WHERE email IN (?, ?)").params(email, otherEmail).update();
  }

  private String issueProof() {
    verification.issue(email);
    return verification.confirm(email, delivered);
  }

  @Test
  void createsOnlyTheVerifiedAccountWithoutStartingASession() {
    String proof = issueProof();
    assertThrows(
        AccountService.InvalidProof.class, () -> accounts.signup(otherEmail, password, proof));
    UUID userId = accounts.signup(email, password, proof);

    var row =
        db.sql(
                "SELECT user_id, account_status, display_name, password_hash"
                    + " FROM account WHERE email = ?")
            .param(email)
            .query()
            .singleRow();
    assertEquals(userId, row.get("user_id"));
    assertEquals("ACTIVE", row.get("account_status"));
    assertEquals(name, row.get("display_name"));
    String hash = (String) row.get("password_hash");
    assertFalse(password.equals(hash));
    assertTrue(encoder.matches(password, hash));
    assertEquals(
        0,
        db.sql("SELECT count(*) FROM refresh_session WHERE user_id = ?")
            .param(userId)
            .query(Integer.class)
            .single());
    assertEquals(0, countAccounts(otherEmail));
  }

  @Test
  void duplicateEmailConsumesTheNewProofAndPreservesTheOriginalAccount() {
    UUID originalId = accounts.signup(email, password, issueProof());
    String freshProof = issueProof();
    assertThrows(
        AccountService.DuplicateEmail.class, () -> accounts.signup(email, password, freshProof));
    assertFalse(verification.consumeSignupProof(email, freshProof));
    assertEquals(
        originalId,
        db.sql("SELECT user_id FROM account WHERE email = ?")
            .param(email)
            .query(UUID.class)
            .single());
  }

  @Test
  void concurrentRequestsUsingOneProofCreateOneAccount() throws Exception {
    String proof = issueProof();
    var start = new CyclicBarrier(2);
    Callable<Boolean> register =
        () -> {
          start.await(5, TimeUnit.SECONDS);
          try {
            accounts.signup(email, password, proof);
            return true;
          } catch (AccountService.InvalidProof invalid) {
            return false;
          }
        };
    try (var pool = Executors.newFixedThreadPool(2)) {
      var first = pool.submit(register);
      var second = pool.submit(register);
      assertNotEquals(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
    }
    assertEquals(1, countAccounts(email));
  }

  private int countAccounts(String address) {
    return db.sql("SELECT count(*) FROM account WHERE email = ?")
        .param(address)
        .query(Integer.class)
        .single();
  }
}
