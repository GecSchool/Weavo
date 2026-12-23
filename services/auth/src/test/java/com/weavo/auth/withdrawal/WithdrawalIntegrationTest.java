package com.weavo.auth.withdrawal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.weavo.auth.session.infrastructure.TokenIssuer;
import com.weavo.auth.withdrawal.application.WithdrawalService;
import com.weavo.auth.withdrawal.infrastructure.CleanupRepository;
import com.weavo.auth.withdrawal.infrastructure.ControlCleanupClient;
import com.weavo.http.AccountAccessKey;
import java.time.Instant;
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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class WithdrawalIntegrationTest {
  private static final String ME = "/auth/v1/me";
  private static final String COMPLETE = "/internal/v1/account-deletions/{job}/complete";
  private static final String CONTROL = UUID.randomUUID().toString();
  private final UUID owner = UUID.randomUUID();
  private final UUID job = UUID.randomUUID();
  private final String key = AccountAccessKey.forUser(owner);
  private String bearer;

  @Autowired MockMvc mvc;
  @Autowired TokenIssuer issuer;
  @Autowired JdbcClient db;
  @Autowired StringRedisTemplate redis;
  @Autowired ObjectMapper json;
  @Autowired WithdrawalService withdrawals;
  @Autowired CleanupRepository cleanup;
  @MockitoBean ControlCleanupClient control;

  @DynamicPropertySource
  static void configure(DynamicPropertyRegistry registry) {
    registry.add("weavo.control.token", () -> CONTROL);
  }

  @BeforeEach
  void prepare() {
    db.sql("INSERT INTO account VALUES (?,?,'unused','test','ACTIVE')")
        .params(owner, owner + "@example.org")
        .update();
    db.sql("INSERT INTO refresh_session VALUES (?,?,?,now()+interval '1 day',NULL)")
        .params(UUID.randomUUID(), owner, UUID.randomUUID().toString())
        .update();
    bearer = "Bearer " + issuer.issue(owner, Instant.now());
  }

  @AfterEach
  void cleanUp() {
    db.sql("DELETE FROM refresh_session WHERE user_id=?").param(owner).update();
    db.sql("DELETE FROM account_cleanup WHERE owner_id=?").param(owner).update();
    db.sql("DELETE FROM account WHERE user_id=?").param(owner).update();
    redis.delete(key);
  }

  @Test
  void lostReceiptBlocksAccessAndRetryReusesTheAcceptedJob() throws Exception {
    when(control.request(owner)).thenThrow(new ControlCleanupClient.Unavailable()).thenReturn(job);
    assertEquals(503, withdraw().getStatus());
    assertBlocked();
    for (int i = 0; i < 2; i++) {
      var response = withdraw();
      assertEquals(202, response.getStatus());
      var body = json.readTree(response.getContentAsByteArray());
      assertEquals("ACCEPTED", body.path("status").stringValue());
      assertEquals(job.toString(), body.path("job_id").stringValue());
    }
    verify(control, times(2)).request(owner);
  }

  @Test
  void recoveryClaimsOnlyOverdueRequestsAndStopsAfterReceipt() throws Exception {
    when(control.request(owner)).thenThrow(new ControlCleanupClient.Unavailable()).thenReturn(job);
    assertEquals(503, withdraw().getStatus());
    withdrawals.retryDue(owner);
    verify(control).request(owner);
    db.sql("UPDATE account_cleanup SET updated_at=now()-interval '1 minute' WHERE owner_id=?")
        .param(owner)
        .update();
    assertTrue(cleanup.due().contains(owner));
    withdrawals.retryDue(owner);
    withdrawals.retryDue(owner);
    var receipt = cleanup.lock(owner).orElseThrow();
    assertEquals("ACCEPTED", receipt.status());
    assertEquals(job, receipt.jobId());
    assertEquals(202, withdraw().getStatus());
    verify(control, times(2)).request(owner);
    assertBlocked();
  }

  @Test
  void definiteFirstRejectionRestoresAccessButLeavesSessionsRevoked() throws Exception {
    when(control.request(owner)).thenThrow(new ControlCleanupClient.Rejected());
    assertEquals(409, withdraw().getStatus());
    assertEquals("ACTIVE", accountStatus());
    assertFalse(redis.hasKey(key));
    assertTrue(
        db.sql("SELECT revoked_at IS NOT NULL FROM refresh_session WHERE user_id=?")
            .param(owner)
            .query(Boolean.class)
            .single());
    assertEquals(200, perform(get(ME).header("Authorization", bearer)).getStatus());
  }

  @Test
  void rejectionOnRetryCannotDisproveAnEarlierAcceptance() throws Exception {
    when(control.request(owner))
        .thenThrow(new ControlCleanupClient.Unavailable())
        .thenThrow(new ControlCleanupClient.Rejected());
    assertEquals(503, withdraw().getStatus());
    assertEquals(503, withdraw().getStatus());
    verify(control, times(2)).request(owner);
    assertBlocked();
  }

  @Test
  void userAndServiceCredentialsAreNotInterchangeable() throws Exception {
    assertEquals(401, perform(delete(ME)).getStatus());
    assertEquals(401, perform(delete(ME).header("Authorization", "Bearer " + CONTROL)).getStatus());
    assertEquals(401, perform(get(ME).header("Authorization", "Bearer " + CONTROL)).getStatus());
    assertEquals(401, perform(post(COMPLETE, job)).getStatus());
    assertEquals(401, perform(post(COMPLETE, job).header("Authorization", bearer)).getStatus());
    assertEquals("ACTIVE", accountStatus());
  }

  @Test
  void onlyTheMatchingJobCanCompleteAndFailureDoesNotDeleteTheAccount() throws Exception {
    when(control.request(owner)).thenReturn(job);
    assertEquals(202, withdraw().getStatus());
    var notice =
        json.createObjectNode().put("owner_id", owner.toString()).put("status", "SUCCEEDED");
    assertEquals(400, complete(job, json.writeValueAsBytes(notice)));
    notice.putNull("error");
    assertEquals(409, complete(UUID.randomUUID(), json.writeValueAsBytes(notice)));
    notice.put("status", "FAILED").putObject("error").put("code", "CLEANUP_FAILED");
    for (int i = 0; i < 2; i++) assertEquals(204, complete(job, json.writeValueAsBytes(notice)));
    assertBlocked();
    assertEquals(
        "CLEANUP_FAILED",
        db.sql("SELECT failure_code FROM account_cleanup WHERE owner_id=?")
            .param(owner)
            .query(String.class)
            .single());
    notice.put("status", "SUCCEEDED").putNull("error");
    assertEquals(204, complete(job, json.writeValueAsBytes(notice)));
    assertTrue(
        db.sql("SELECT user_id FROM account WHERE user_id=?")
            .param(owner)
            .query(UUID.class)
            .optional()
            .isEmpty());
  }

  private void assertBlocked() throws Exception {
    assertEquals("WITHDRAWING", accountStatus());
    assertEquals("WITHDRAWING", redis.opsForValue().get(key));
    assertEquals(403, perform(get(ME).header("Authorization", bearer)).getStatus());
  }

  private String accountStatus() {
    return db.sql("SELECT account_status FROM account WHERE user_id=?")
        .param(owner)
        .query(String.class)
        .single();
  }

  private MockHttpServletResponse withdraw() throws Exception {
    return perform(delete(ME).header("Authorization", bearer));
  }

  private int complete(UUID id, byte[] body) throws Exception {
    return perform(
            post(COMPLETE, id)
                .header("Authorization", "Bearer " + CONTROL)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .getStatus();
  }

  private MockHttpServletResponse perform(RequestBuilder request) throws Exception {
    return mvc.perform(request).andReturn().getResponse();
  }
}
