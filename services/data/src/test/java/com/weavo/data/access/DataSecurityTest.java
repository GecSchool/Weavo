package com.weavo.data.access;

import static com.weavo.data.access.ProjectAccessClient.Result.ALLOWED;
import static com.weavo.data.access.ProjectAccessClient.Result.DENIED;
import static com.weavo.data.access.ProjectAccessClient.Result.UNAVAILABLE;
import static com.weavo.data.access.ProjectAccessClient.Scope.MANAGE;
import static com.weavo.data.access.ProjectAccessClient.Scope.READ;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.weavo.data.key.application.KeyService;
import com.weavo.data.record.application.RecordService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class DataSecurityTest {
  @Autowired MockMvc mvc;
  @MockitoBean JwtDecoder jwt;
  @MockitoBean ProjectKeys keys;
  @MockitoBean KeyUsage usage;
  @MockitoBean ProjectAccessClient control;
  @MockitoBean KeyService keyService;
  @MockitoBean RecordService recordService;
  private final UUID project = UUID.randomUUID(), user = UUID.randomUUID(), key = UUID.randomUUID();
  private final String root = "/api/projects/" + project;
  private final String list = root + "/v1/records";

  /** 컨트롤러에 도달한 요청의 인증 주체를 응답에 담는다. */
  @BeforeEach
  void echoPrincipal() {
    when(recordService.list(any(), anyInt(), any()))
        .thenAnswer(call -> new RecordService.Page(List.of(caller()), 1, 0, false));
    when(recordService.find(any(), anyInt(), anyLong(), any())).thenAnswer(call -> caller());
  }

  private static Map<String, Object> caller() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth.getPrincipal() instanceof DataAccessFilter.KeyPrincipal key
        && auth.getCredentials() == null) return Map.of("caller", key.keyId().toString());
    return Map.of("caller", auth.getName());
  }

  @Test
  void keyReadsListAndDetailWithoutUserAuth() throws Exception {
    when(keys.findActiveKey(project, "example")).thenReturn(Optional.of(key));
    when(control.forKey(project, key)).thenReturn(ALLOWED);
    for (String url : new String[] {list, list + "/1"}) {
      mvc.perform(
              get(url)
                  .header("X-API-Key", "example")
                  .header("X-Principal-Id", user)
                  .header("X-Access-Scope", "MANAGE"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.data..caller").value(key.toString()));
    }
    verifyNoInteractions(jwt);
    verify(usage, times(2)).recordUse(key);
  }

  @Test
  void webRequestsUseTokenSubjectAndCorrectScopeWithoutKeyQuota() throws Exception {
    token();
    when(control.forUser(project, user, READ)).thenReturn(ALLOWED);
    when(control.forUser(project, user, MANAGE)).thenReturn(ALLOWED, DENIED);
    mvc.perform(get(list).header("Authorization", "Bearer web"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data[0].caller").value(user.toString()));
    mvc.perform(get(root + "/keys").header("Authorization", "Bearer web"))
        .andExpect(status().isOk());
    mvc.perform(get(root + "/keys").header("Authorization", "Bearer web"))
        .andExpect(status().isForbidden());
    verifyNoInteractions(keys, usage);
  }

  @Test
  void rejectsMixedCredentialsMissingKeysAndManagementWithKeys() throws Exception {
    token();
    mvc.perform(get(list)).andExpect(status().isUnauthorized());
    mvc.perform(get(list).header("X-API-Key", "example").header("Authorization", "Bearer web"))
        .andExpect(status().isBadRequest());
    mvc.perform(get(list).header("X-API-Key", "one", "two")).andExpect(status().isBadRequest());
    mvc.perform(get(root + "/keys").header("X-API-Key", "example"))
        .andExpect(status().isForbidden());
    mvc.perform(get(list + "/1/extra").header("X-API-Key", "example"))
        .andExpect(status().isForbidden());
    mvc.perform(post(root + "/keys").header("X-API-Key", "example"))
        .andExpect(status().isForbidden());
    mvc.perform(delete(root + "/keys/" + key).header("X-API-Key", "example"))
        .andExpect(status().isForbidden());
    mvc.perform(get(list).header("X-API-Key", "revoked")).andExpect(status().isUnauthorized());
    verifyNoInteractions(control, usage, keyService);
  }

  @Test
  void rejectsBeforeControllerOnLimitOutageOrDenial() throws Exception {
    when(keys.findActiveKey(project, "example")).thenReturn(Optional.of(key));
    when(usage.retryAfterSeconds(key))
        .thenReturn(7L, 0L, 0L)
        .thenThrow(new DataRetrievalFailureException("offline"));
    when(control.forKey(project, key)).thenReturn(DENIED, UNAVAILABLE);
    mvc.perform(get(list).header("X-API-Key", "example"))
        .andExpect(status().isTooManyRequests())
        .andExpect(header().string("Retry-After", "7"));
    verifyNoInteractions(control);
    mvc.perform(get(list).header("X-API-Key", "example")).andExpect(status().isForbidden());
    mvc.perform(get(list).header("X-API-Key", "example"))
        .andExpect(status().isServiceUnavailable());
    mvc.perform(get(list).header("X-API-Key", "example"))
        .andExpect(status().isServiceUnavailable());
    verify(usage, never()).recordUse(key);
    verify(control, times(2)).forKey(project, key);
  }

  @Test
  void reportsKeyServiceFailureInsteadOfAcceptingTheJwt() throws Exception {
    when(jwt.decode("web"))
        .thenThrow(new org.springframework.security.oauth2.jwt.JwtException("offline"));
    mvc.perform(get(list).header("Authorization", "Bearer web"))
        .andExpect(status().isServiceUnavailable());
    verifyNoInteractions(control, keys, usage);
  }

  @Test
  void preservesErrorDispatchButDoesNotOpenErrorPathToClients() throws Exception {
    mvc.perform(get("/error")).andExpect(status().isUnauthorized());
    mvc.perform(
            get("/error")
                .requestAttr(jakarta.servlet.RequestDispatcher.ERROR_STATUS_CODE, 404)
                .with(request -> {
                  request.setDispatcherType(jakarta.servlet.DispatcherType.ERROR);
                  request.setAttribute(jakarta.servlet.RequestDispatcher.ERROR_REQUEST_URI, list);
                  return request;
                }))
        .andExpect(status().isNotFound());
  }

  private void token() {
    when(jwt.decode("web"))
        .thenReturn(
            Jwt.withTokenValue("web")
                .header("alg", "RS256")
                .subject(user.toString())
                .expiresAt(Instant.now().plusSeconds(60))
                .build());
  }
}
