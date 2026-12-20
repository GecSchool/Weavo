package com.weavo.ingestion.collection.domain;

import com.weavo.ingestion.query.QueryProbe;
import com.weavo.testing.FlowSuite;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = "weavo.control.token=control-test")
@AutoConfigureMockMvc
class IngestionFlowTest {
  @Autowired JdbcClient db;
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired TransactionTemplate transactions;

  @TestFactory
  List<DynamicTest> contractFlows() throws Exception {
    var queries = new QueryProbe(db, mvc, json, transactions);
    return FlowSuite.tests(
        "ingestion",
        Map.of(
            "latest",
            queries::latest,
            "resolve",
            queries::resolve,
            "writeMode",
            input -> {
              var mode = WriteMode.valueOf(input.path("mode").stringValue());
              try {
                return Map.of(
                    "change",
                    mode.requiredChange(input.path("hasChange").booleanValue())
                        .map(Enum::name)
                        .orElse("NONE"));
              } catch (IllegalArgumentException missing) {
                return Map.of("rejected", true);
              }
            }));
  }
}
