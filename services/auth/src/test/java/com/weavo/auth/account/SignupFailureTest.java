package com.weavo.auth.account;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.weavo.auth.account.api.SignupController;
import com.weavo.auth.account.application.AccountService;
import com.weavo.auth.account.infrastructure.AccountRepository;
import com.weavo.auth.session.infrastructure.RefreshSessionRepository;
import com.weavo.auth.verification.application.VerificationService;
import com.weavo.http.ApiExceptionHandler;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

class SignupFailureTest {
  private final VerificationService verification = mock(VerificationService.class);
  private final PasswordEncoder encoder = mock(PasswordEncoder.class);
  private final AccountRepository repository = mock(AccountRepository.class);
  private final MockMvc mvc =
      MockMvcBuilders.standaloneSetup(
              new SignupController(
                  new AccountService(
                      verification, encoder, repository, mock(RefreshSessionRepository.class))))
          .setControllerAdvice(new ApiExceptionHandler())
          .build();

  @Test
  void rejectsInvalidRequestsBeforeConsumingProof() throws Exception {
    mvc.perform(post("/auth/v1/signup").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
    mvc.perform(
            post("/auth/v1/signup").contentType(MediaType.APPLICATION_JSON).content(request("")))
        .andExpect(status().is(422))
        .andExpect(jsonPath("$.error.code").value("INVALID_PASSWORD"));
    verifyNoInteractions(verification, encoder, repository);
  }

  @Test
  void storageFailureAfterConsumptionRequiresReverification() throws Exception {
    when(verification.consumeSignupProof(anyString(), anyString())).thenReturn(true, false);
    when(encoder.encode(anyString())).thenReturn("encoded");
    when(repository.insertActive(any(), anyString(), anyString(), anyString()))
        .thenThrow(new DataAccessResourceFailureException("offline"));
    byte[] body = request("A1!" + UUID.randomUUID());
    mvc.perform(post("/auth/v1/signup").contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.error.retryable").value(false));
    mvc.perform(post("/auth/v1/signup").contentType(MediaType.APPLICATION_JSON).content(body))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error.code").value("INVALID_VERIFICATION_TOKEN"));
    verify(repository).insertActive(any(), eq("test@example.org"), eq("encoded"), eq("test"));
  }

  private byte[] request(String password) {
    return JsonMapper.shared()
        .writeValueAsBytes(
            Map.of(
                "email",
                "test@example.org",
                "password",
                password,
                "verification_token",
                UUID.randomUUID().toString()));
  }
}
