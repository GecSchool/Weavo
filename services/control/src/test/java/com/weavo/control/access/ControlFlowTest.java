package com.weavo.control.access;

import com.weavo.control.collection.domain.LatestRecordCoverage;
import com.weavo.control.collection.domain.LatestRecordCoverage.Target;
import com.weavo.testing.FlowSuite;
import com.weavo.testing.HttpStub;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import tools.jackson.databind.JsonNode;

class ControlFlowTest {
  @TestFactory
  List<DynamicTest> contractFlows() throws Exception {
    return FlowSuite.tests(
        "control",
        Map.of(
            "latestTargets",
            input -> {
              var source = UUID.randomUUID();
              var requested = targets(input.path("requested"));
              var returned = targets(input.path("returned"));
              try {
                LatestRecordCoverage.verify(
                    source,
                    requested,
                    input.path("wrongSource").asBoolean(false) ? UUID.randomUUID() : source,
                    returned);
                return Map.of("valid", true);
              } catch (IllegalArgumentException invalid) {
                return Map.of("valid", false);
              }
            },
            "account",
            input -> {
              var user = UUID.randomUUID();
              try (var stub = new HttpStub()) {
                stub.expect(
                    "GET",
                    "/internal/v1/accounts/" + user + "/access-status",
                    200,
                    "{\"user_id\":\""
                        + user
                        + "\",\"access_status\":\""
                        + input.path("state").stringValue()
                        + "\"}");
                return Map.of(
                    "decision",
                    new AccountAccessClient(stub.origin(), "test-service").lookup(user).name());
              }
            }));
  }

  private List<Target> targets(JsonNode values) {
    var result = new java.util.ArrayList<Target>();
    for (var value : values)
      result.add(
          new Target(new UUID(0, value.get(0).intValue()), new UUID(0, value.get(1).intValue())));
    return result;
  }
}
