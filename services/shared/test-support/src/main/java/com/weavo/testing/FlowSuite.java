package com.weavo.testing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DynamicTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 테스트 어댑터는 입력만 받는다. 기대값은 실행 결과와 독립적으로 비교한다. */
public final class FlowSuite {
  private FlowSuite() {}

  private static final JsonMapper JSON = JsonMapper.shared();

  @FunctionalInterface
  public interface Probe {
    Object observe(JsonNode input) throws Exception;
  }

  public static List<DynamicTest> tests(String service, Map<String, Probe> probes)
      throws IOException {
    String selection = System.getProperty("weavo.scenario", "");
    boolean strict = Boolean.getBoolean("weavo.acceptance");
    boolean report = Boolean.getBoolean("weavo.report");
    var tests = new ArrayList<DynamicTest>();
    var ids = new HashSet<String>();
    var unused = new HashSet<>(probes.keySet());
    var resource = FlowSuite.class.getResourceAsStream("/acceptance/" + service + ".tsv");
    if (resource == null) throw new IOException("Missing scenarios for " + service);
    try (var lines = new BufferedReader(new InputStreamReader(resource, StandardCharsets.UTF_8))) {
      for (String line : lines.lines().toList()) {
        if (line.startsWith("#") || line.isBlank()) continue;
        String[] parts = line.split("\\t", -1);
        if (parts.length != 7 || !ids.add(parts[0]))
          throw new IOException("Invalid scenario " + parts[0]);
        String id = parts[0], adapter = parts[3];
        var input = JSON.readTree(parts[5]);
        var expected = JSON.readTree(parts[6]);
        if (!input.isObject() || !expected.isObject() || expected.isEmpty())
          throw new IOException(id);
        // 구현을 시작할 때는 단일 ID로 연결하고, 입력 처리가 같아지면 묶음 이름으로 연결한다.
        String binding = probes.containsKey(id) ? id : adapter;
        var probe = probes.get(binding);
        unused.remove(binding);
        if (!selection.isEmpty() && !selection.equals(id)) continue;
        if (!strict && !report && probe == null) continue;
        tests.add(
            DynamicTest.dynamicTest(
                id + " [" + adapter + "] " + parts[1] + " " + parts[4],
                () -> {
                  if (probe == null) {
                    var reason =
                        "미연결 " + service + " / " + adapter + " / " + id + " — 실제 서비스 호출을 연결하세요.";
                    if (strict) fail(reason);
                    org.junit.jupiter.api.Assumptions.abort(reason);
                  }
                  Object actual = probe.observe(input);
                  assertEquals(expected, JSON.readTree(JSON.writeValueAsString(actual)), id);
                }));
      }
    }
    if (!unused.isEmpty()) throw new IOException("No cases for " + unused);
    if (tests.isEmpty())
      throw new IOException("No runnable scenarios for " + service + " " + selection);
    return tests;
  }
}
