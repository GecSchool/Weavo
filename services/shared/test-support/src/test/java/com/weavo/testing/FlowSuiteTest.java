package com.weavo.testing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FlowSuiteTest {
  @Test
  void runsASingleCaseBeforeTheWholeAdapterExists() throws Throwable {
    var tests =
        FlowSuite.tests(
            "example", Map.of("one", input -> Map.of("value", input.path("n").intValue())));
    assertEquals(1, tests.size());
    tests.getFirst().getExecutable().execute();
  }

  @Test
  void rejectsIncorrectAndMissingObservations() throws Exception {
    var tests =
        FlowSuite.tests(
            "example", Map.of("read", input -> Map.of("value", 0), "two", input -> Map.of()));
    assertEquals(2, tests.size());
    for (var test : tests) assertThrows(AssertionError.class, () -> test.getExecutable().execute());
  }

  @Test
  void rejectsMistypedBindings() {
    assertThrows(
        IOException.class, () -> FlowSuite.tests("example", Map.of("typo", input -> Map.of())));
  }
}
