package com.weavo.auth.withdrawal.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class ControlCleanupClientTest {
  private final UUID owner = UUID.randomUUID();
  private final UUID job = UUID.randomUUID();
  private final String token = UUID.randomUUID().toString();
  private final AtomicInteger requests = new AtomicInteger();
  private HttpServer server;
  private URI origin;
  private ControlCleanupClient client;

  @BeforeEach
  void start() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    client = new ControlCleanupClient(origin, token);
    server.start();
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  @Test
  void sendsOnlyOwnerWithServiceCredentialsAndReturnsAcceptedJob() {
    respond(202, accepted());
    assertEquals(job, client.request(owner));
    assertEquals(1, requests.get());
  }

  @ParameterizedTest
  @ValueSource(ints = {400, 403, 422})
  void recognizesDefinitiveRejection(int status) {
    respond(status, "{}");
    assertThrows(ControlCleanupClient.Rejected.class, () -> client.request(owner));
    assertEquals(1, requests.get());
  }

  @ParameterizedTest
  @ValueSource(ints = {200, 307, 408, 500, 503})
  void neitherRetriesNorFollowsRedirectsForUncertainResults(int status) {
    respond(status, accepted());
    assertThrows(ControlCleanupClient.Unavailable.class, () -> client.request(owner));
    assertEquals(1, requests.get());
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{",
        "{}",
        "{\"status\":\"ACCEPTED\"}",
        "{\"status\":\"FAILED\",\"job_id\":\"20549fac-0901-42bd-be1d-4acad93965bc\"}",
        "{\"status\":\"ACCEPTED\",\"job_id\":\"20549FAC-0901-42BD-BE1D-4ACAD93965BC\"}",
        "{\"status\":\"ACCEPTED\",\"job_id\":\"20549fac-0901-12bd-be1d-4acad93965bc\"}"
      })
  void malformedReceiptsLeaveAcceptanceUncertain(String body) {
    respond(202, body);
    assertThrows(ControlCleanupClient.Unavailable.class, () -> client.request(owner));
  }

  @Test
  void rejectsInvalidConfigurationBeforeSending() {
    respond(202, accepted());
    var missingToken = new ControlCleanupClient(origin, " ");
    var invalidOrigin = new ControlCleanupClient(origin.resolve("/path"), token);
    assertThrows(ControlCleanupClient.Unavailable.class, missingToken::requireConfigured);
    assertThrows(ControlCleanupClient.Unavailable.class, invalidOrigin::requireConfigured);
    assertThrows(ControlCleanupClient.Unavailable.class, () -> missingToken.request(owner));
    assertEquals(0, requests.get());
  }

  private String accepted() {
    return "{\"job_id\":\"" + job + "\",\"status\":\"ACCEPTED\"}";
  }

  private void respond(int status, String body) {
    server.createContext(
        "/internal/v1/account-deletions",
        exchange -> {
          try (exchange) {
            requests.incrementAndGet();
            var payload = JsonMapper.shared().readTree(exchange.getRequestBody());
            if (!"POST".equals(exchange.getRequestMethod())
                || !"/internal/v1/account-deletions".equals(exchange.getRequestURI().toString())
                || !("Bearer " + token)
                    .equals(exchange.getRequestHeaders().getFirst("Authorization"))
                || payload.size() != 1
                || !owner.toString().equals(payload.path("owner_id").stringValue())) {
              exchange.sendResponseHeaders(500, -1);
              return;
            }
            if (status == 307)
              exchange.getResponseHeaders().set("Location", "/internal/v1/account-deletions");
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
          }
        });
  }
}
