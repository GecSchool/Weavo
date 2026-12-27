package com.weavo.auth.session;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.weavo.auth.account.infrastructure.AccountRepository;
import com.weavo.auth.account.infrastructure.AccountRepository.LoginAccount;
import com.weavo.auth.session.api.SessionController;
import com.weavo.auth.session.application.SessionService;
import com.weavo.auth.session.infrastructure.RefreshSessionRepository;
import com.weavo.auth.session.infrastructure.TokenIssuer;
import com.weavo.http.ApiExceptionHandler;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.cors.CorsConfiguration;
import tools.jackson.databind.json.JsonMapper;

class LoginFailureTest {
  private final UUID user = UUID.randomUUID();
  private final String email = user + "@example.org";
  private final String password = UUID.randomUUID().toString();
  private final TokenIssuer issuer = mock(TokenIssuer.class);
  private final RefreshSessionRepository sessions = mock(RefreshSessionRepository.class);
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    var accounts = mock(AccountRepository.class);
    var passwords = mock(PasswordEncoder.class);
    when(accounts.lockByEmail(email))
        .thenReturn(Optional.of(new LoginAccount(user, "encoded", "ACTIVE")));
    when(passwords.matches(password, "encoded")).thenReturn(true);
    var service = new SessionService(accounts, passwords, sessions, issuer, Duration.ofHours(1));
    mvc =
        MockMvcBuilders.standaloneSetup(new SessionController(service, new CorsConfiguration()))
            .setControllerAdvice(new ApiExceptionHandler())
            .build();
  }

  @Test
  void missingSigningKeyCannotCreateASession() throws Exception {
    when(issuer.issue(eq(user), any())).thenThrow(new TokenIssuer.Unavailable());
    assertUnavailable();
    verifyNoInteractions(sessions);
  }

  @Test
  void insertFailureDoesNotReturnTokensOrACookie() throws Exception {
    when(issuer.issue(eq(user), any())).thenReturn(UUID.randomUUID().toString());
    doThrow(new DataAccessResourceFailureException("unavailable"))
        .when(sessions)
        .insert(eq(user), anyString(), any());
    assertUnavailable();
  }

  private void assertUnavailable() throws Exception {
    var body = JsonMapper.shared().writeValueAsBytes(Map.of("email", email, "password", password));
    var response =
        mvc.perform(post("/auth/v1/login").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.error.code").value("SERVICE_UNAVAILABLE"))
            .andReturn()
            .getResponse();
    assertFalse(response.containsHeader("Set-Cookie"));
    assertFalse(response.getContentAsString().contains("_token"));
  }
}
