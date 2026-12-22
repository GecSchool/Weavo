package com.weavo.data.record.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.weavo.data.record.application.CursorCodec;
import com.weavo.data.record.application.RecordService;
import com.weavo.data.record.infrastructure.RecordQuery;
import com.weavo.data.record.infrastructure.SourceMappingClient;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;

class RecordControllerTest {
  @Test
  void reportsDatabaseOutageWithoutCallingControl() throws Exception {
    var query = mock(RecordQuery.class);
    var sources = mock(SourceMappingClient.class);
    var transactions = mock(PlatformTransactionManager.class);
    when(query.find(any(), anyLong())).thenThrow(new DataAccessResourceFailureException("offline"));
    var controller =
        new RecordController(
            new RecordService(query, sources, new CursorCodec("a".repeat(32)), transactions));

    when(transactions.getTransaction(any()))
        .thenThrow(new CannotCreateTransactionException("offline"));

    var mvc = MockMvcBuilders.standaloneSetup(controller).build();
    for (var path : new String[] {"/v1/records", "/v1/records/1"}) {
      mvc.perform(get("/api/projects/" + UUID.randomUUID() + path))
          .andExpect(status().isServiceUnavailable())
          .andExpect(jsonPath("$.error.code").value("DATA_UNAVAILABLE"))
          .andExpect(jsonPath("$.error.retryable").value(true));
    }
    verifyNoInteractions(sources);
  }
}
