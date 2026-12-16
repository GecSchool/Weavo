package com.weavo.data.access;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ProjectAccessClientTest {
  @Test
  void sendsOnlyScopedPrincipalAndRequiresMatchingDecision() throws Exception {
    UUID project = UUID.randomUUID(), key = UUID.randomUUID();
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    var count = new AtomicInteger();
    server.createContext(
        "/internal/v1/projects/" + project + "/access",
        exchange -> {
          try (exchange) {
            var headers = exchange.getRequestHeaders();
            if (!"GET".equals(exchange.getRequestMethod())
                || !"Bearer test-service".equals(headers.getFirst("Authorization"))
                || !"API_KEY".equals(headers.getFirst("X-Principal-Type"))
                || !"READ".equals(headers.getFirst("X-Access-Scope"))
                || !key.toString().equals(headers.getFirst("X-Principal-Id"))
                || headers.containsKey("X-API-Key")
                || exchange.getRequestURI().getRawQuery() != null) {
              exchange.sendResponseHeaders(400, -1);
              return;
            }
            int n = count.incrementAndGet();
            if (n > 2) {
              exchange.sendResponseHeaders(n == 3 ? 403 : 503, -1);
              return;
            }
            var body =
                ("{\"project_id\":\""
                        + (n == 1 ? project : UUID.randomUUID())
                        + "\",\"allowed\":true}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
          }
        });
    server.start();
    try {
      var origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
      var client = new ProjectAccessClient(origin, "test-service");
      assertThat(client.forKey(project, key)).isEqualTo(ProjectAccessClient.Result.ALLOWED);
      assertThat(client.forKey(project, key)).isEqualTo(ProjectAccessClient.Result.UNAVAILABLE);
      assertThat(client.forKey(project, key)).isEqualTo(ProjectAccessClient.Result.DENIED);
      assertThat(client.forKey(project, key)).isEqualTo(ProjectAccessClient.Result.UNAVAILABLE);
    } finally {
      server.stop(0);
    }
  }
}
