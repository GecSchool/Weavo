package com.weavo.auth.verification.domain;

import com.weavo.testing.FlowSuite;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

class AuthFlowTest {
  @TestFactory
  List<DynamicTest> contractFlows() throws Exception {
    return FlowSuite.tests(
        "auth",
        Map.of(
            "codeWindow",
            input -> {
              var created = Instant.parse("2026-01-01T00:00:00Z");
              var window = new VerificationWindow(created, input.path("failures").intValue());
              return Map.of(
                  "allowed",
                  window.allowsAttemptAt(created.plusSeconds(input.path("ageSeconds").intValue())),
                  "proofSeconds",
                  VerificationWindow.PROOF_TTL.toSeconds());
            }));
  }
}
