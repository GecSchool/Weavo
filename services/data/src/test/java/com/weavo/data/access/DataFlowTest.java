package com.weavo.data.access;

import com.weavo.data.PeerServices;
import com.weavo.data.key.KeyProbe;
import com.weavo.data.key.application.KeyService;
import com.weavo.data.record.RecordProbe;
import com.weavo.data.record.domain.FieldFilter;
import com.weavo.testing.FlowSuite;
import com.weavo.testing.HttpStub;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
class DataFlowTest {
  private static final PeerServices PEERS = startPeers();

  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;
  @Autowired JdbcClient db;
  @Autowired KeyService keyService;
  @Autowired StringRedisTemplate redis;

  @DynamicPropertySource
  static void peers(DynamicPropertyRegistry registry) {
    PEERS.register(registry);
  }

  @AfterAll
  static void stop() {
    PEERS.close();
  }

  @TestFactory
  List<DynamicTest> contractFlows() throws Exception {
    var keys = new KeyProbe(mvc, json, db, PEERS);
    var records = new RecordProbe(mvc, json, db, PEERS, keyService, redis);
    var probes = new HashMap<String, FlowSuite.Probe>();
    // 한도 계수는 Redis가 있어야 확인할 수 있다.
    if (System.getenv("WEAVO_TEST_REDIS_PORT") != null) {
      probes.put("data-revoke-key", keys::revoke);
      probes.put("data-quota", keys::quota);
      probes.put("data-web", records::web);
      probes.put("data-key", records::key);
    }
    probes.put("data-issue-key", keys::issue);
    probes.put("data-jwks", keys::cachedJwks);
    probes.put("data-detail", records::detail);
    probes.put("data-cursor", records::cursor);
    probes.put("data-query", records::query);
    probes.put("data-mapping", records::mapping);
    probes.putAll(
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
    return FlowSuite.tests("data", probes);
  }

  private static PeerServices startPeers() {
    try {
      return new PeerServices();
    } catch (Exception failure) {
      throw new ExceptionInInitializerError(failure);
    }
  }
}
