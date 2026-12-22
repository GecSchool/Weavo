package com.weavo.ingestion.collection.domain;

import com.weavo.ingestion.collection.DatasetProbe;
import com.weavo.ingestion.collection.IngestFixture;
import com.weavo.ingestion.collection.IngestProbe;
import com.weavo.ingestion.collection.infrastructure.RecordWriter;
import com.weavo.ingestion.dataset.ChangeProbe;
import com.weavo.ingestion.dataset.DatasetService;
import com.weavo.ingestion.job.CommandHandler;
import com.weavo.ingestion.job.ReceiptService;
import com.weavo.ingestion.query.QueryProbe;
import com.weavo.ingestion.schema.SchemaProbe;
import com.weavo.ingestion.schema.SchemaService;
import com.weavo.testing.FlowSuite;
import java.util.HashMap;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = "weavo.control.token=control-test")
@AutoConfigureMockMvc
class IngestionFlowTest {
  @Autowired JdbcClient db;
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired TransactionTemplate transactions;
  @Autowired CommandHandler handler;
  @Autowired DatasetService datasets;
  @Autowired SchemaService schemaService;
  @Autowired ReceiptService receipts;
  @Autowired RecordWriter writer;

  @TestFactory
  List<DynamicTest> contractFlows() throws Exception {
    var queries = new QueryProbe(db, mvc, json, transactions);
    var changes = new ChangeProbe(db, handler);
    var schemas = new SchemaProbe(db, handler);
    var probes = new HashMap<String, FlowSuite.Probe>();
    probes.put("writeMode", IngestionFlowTest::writeMode);
    probes.put("latest", queries::latest);
    probes.put("resolve", queries::resolve);
    probes.put("ingestion-change-open", changes::open);
    probes.put("ingestion-change-end", changes::end);
    probes.put("ingestion-prepare", schemas::prepare);
    probes.put("ingestion-schema-order", schemas::order);
    probes.put("ingestion-closed-change", schemas::closed);
    probes.put("ingestion-schema-stale", schemas::stale);
    var services = new IngestFixture.Services(db, datasets, schemaService, receipts, writer);
    probes.putAll(new IngestProbe(services).probes());
    probes.putAll(new DatasetProbe(services).probes());
    return FlowSuite.tests("ingestion", probes);
  }

  private static Object writeMode(JsonNode input) {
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
  }
}
