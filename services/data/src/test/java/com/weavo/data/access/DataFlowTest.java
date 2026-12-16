package com.weavo.data.access;

import com.weavo.data.record.domain.FieldFilter;
import com.weavo.testing.FlowSuite;
import com.weavo.testing.HttpStub;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

class DataFlowTest {
  @TestFactory
  List<DynamicTest> contractFlows() throws Exception {
    return FlowSuite.tests(
        "data",
        Map.of(
            "filter",
            input ->
                Map.of(
                    "supported",
                    FieldFilter.supports(
                        input.path("fieldType").stringValue(),
                        input.path("operator").stringValue())),
            "access",
            input -> {
              var project = UUID.randomUUID();
              try (var stub = new HttpStub()) {
                stub.expect(
                    "GET",
                    "/internal/v1/projects/" + project + "/access",
                    input.path("status").intValue(),
                    "{}");
                var result =
                    new ProjectAccessClient(stub.origin(), "test-service")
                        .forKey(project, UUID.randomUUID());
                return Map.of("decision", result.name());
              }
            }));
  }
}
