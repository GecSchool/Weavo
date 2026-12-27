package com.weavo.auth.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.weavo.auth.account.infrastructure.AccountRepository;
import com.weavo.auth.verification.api.VerificationController;
import com.weavo.auth.verification.application.VerificationService;
import com.weavo.auth.verification.infrastructure.MailClient;
import com.weavo.auth.verification.infrastructure.VerificationStore;
import java.util.ArrayDeque;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class VerificationAvailabilityTest {
  @Test
  void resetIsAcceptedBeforeDeliveryAndSupersededMailIsNotSent() {
    var store = mock(VerificationStore.class);
    var mail = mock(MailClient.class);
    var accounts = mock(AccountRepository.class);
    var queue = new ArrayDeque<Runnable>();
    var service =
        new VerificationService(store, mail, accounts, queue::add, UUID.randomUUID().toString());
    when(accounts.activeIdByEmail(anyString())).thenReturn(Optional.of(UUID.randomUUID()));
    when(store.issue(anyString(), anyString(), anyString(), anyString())).thenReturn(true);
    service.sendReset("test@example.org");
    assertEquals(1, queue.size());
    verify(mail, never()).sendResetCode(anyString(), anyString());
    when(store.pending(anyString(), anyString())).thenReturn(false);
    queue.remove().run();
    verify(mail, never()).sendResetCode(anyString(), anyString());
  }

  @Test
  void resetReportsCommonStorageFailureWithoutSendingMail() throws Exception {
    var store = mock(VerificationStore.class);
    var mail = mock(MailClient.class);
    var accounts = mock(AccountRepository.class);
    var service =
        new VerificationService(store, mail, accounts, Runnable::run, UUID.randomUUID().toString());
    var mvc = MockMvcBuilders.standaloneSetup(new VerificationController(service)).build();
    when(accounts.activeIdByEmail(anyString()))
        .thenReturn(Optional.empty(), Optional.of(UUID.randomUUID()));
    when(store.issue(anyString(), anyString(), anyString(), anyString()))
        .thenThrow(new RedisConnectionFailureException("offline"));
    for (int i = 0; i < 2; i++) {
      mvc.perform(
              post("/auth/v1/password-reset-requests")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"email\":\"test@example.org\"}"))
          .andExpect(status().isServiceUnavailable())
          .andExpect(jsonPath("$.error.retryable").value(true));
    }
    verify(mail, never()).sendResetCode(anyString(), anyString());
  }

  @Test
  void redisFailureSendsNoEmailAndIssuesNoProof() throws Exception {
    var store = mock(VerificationStore.class);
    var mail = mock(MailClient.class);
    var service =
        new VerificationService(
            store,
            mail,
            mock(AccountRepository.class),
            Runnable::run,
            UUID.randomUUID().toString());
    var mvc = MockMvcBuilders.standaloneSetup(new VerificationController(service)).build();
    var unavailable = new RedisConnectionFailureException("offline");
    when(store.issue(anyString(), anyString(), anyString())).thenThrow(unavailable);
    when(store.confirm(anyString(), anyString(), anyString())).thenThrow(unavailable);

    mvc.perform(
            post("/auth/v1/email-verifications")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"test@example.org\"}"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.error.retryable").value(true));
    mvc.perform(
            post("/auth/v1/email-verifications/confirm")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"test@example.org\",\"code\":\"012345\"}"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.error.retryable").value(true))
        .andExpect(jsonPath("$.verification_token").doesNotExist());
    verifyNoInteractions(mail);
  }
}
