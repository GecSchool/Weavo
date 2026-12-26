package com.weavo.data.record.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.weavo.data.record.application.RecordService;
import com.weavo.data.record.infrastructure.RecordQuery;
import com.weavo.data.record.infrastructure.SourceMappingClient;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class RecordControllerTest {
  @Test
  void reportsDatabaseOutageWithoutCallingControl() throws Exception {
    var query = mock(RecordQuery.class);
    var sources = mock(SourceMappingClient.class);
    when(query.find(any(), anyLong())).thenThrow(new DataAccessResourceFailureException("offline"));
    var controller = new RecordController(new RecordService(query, sources));

    MockMvcBuilders.standaloneSetup(controller)
        .build()
        .perform(get("/api/projects/" + UUID.randomUUID() + "/v1/records/1"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.error.code").value("DATA_UNAVAILABLE"))
        .andExpect(jsonPath("$.error.retryable").value(true));
    verifyNoInteractions(sources);
  }
}
