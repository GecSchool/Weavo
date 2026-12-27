package com.weavo.data.key.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.weavo.data.key.application.KeyService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;

class KeyControllerTest {
  private final KeyService keys = mock(KeyService.class);
  private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new KeyController(keys)).build();
  private final String root = "/api/projects/" + UUID.randomUUID() + "/keys";

  @Test
  void reportsDatabaseOutageAsUnavailable() throws Exception {
    when(keys.list(any())).thenThrow(new DataAccessResourceFailureException("offline"));
    when(keys.issue(any(), any())).thenThrow(new CannotCreateTransactionException("offline"));
    doThrow(new DataAccessResourceFailureException("offline")).when(keys).revoke(any(), any());

    mvc.perform(get(root))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.error.code").value("KEY_UNAVAILABLE"))
        .andExpect(jsonPath("$.error.retryable").value(true));
    mvc.perform(post(root).contentType("application/json").content("{\"name\":\"a\"}"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.error.retryable").value(false));
    mvc.perform(delete(root + "/" + UUID.randomUUID()))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.error.retryable").value(true));
  }
}
