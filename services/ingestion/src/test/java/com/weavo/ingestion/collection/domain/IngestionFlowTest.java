package com.weavo.ingestion.collection.domain;

import com.weavo.testing.FlowSuite;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

class IngestionFlowTest {
  @TestFactory
  List<DynamicTest> contractFlows() throws Exception {
    return FlowSuite.tests(
        "ingestion",
        Map.of(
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
