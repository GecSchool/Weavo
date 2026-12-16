package com.weavo.http;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AccountAccessClientTest {
  private final UUID user = UUID.randomUUID();
  private HttpServer server;
  private URI origin;

  @BeforeEach
  void start() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    server.start();
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  @ParameterizedTest
  @CsvSource({"ACTIVE,ACTIVE", "WITHDRAWING,BLOCKED", "DELETED,BLOCKED", "UNKNOWN,UNAVAILABLE"})
  void checksStatusWithServiceCredentials(String status, AccountAccessClient.Access expected) {
    respond(user, status);
    assertThat(new AccountAccessClient(origin, "example").lookup(user)).isEqualTo(expected);
  }

  @Test
  void rejectsUnrelatedOrMissingAccount() {
    respond(UUID.randomUUID(), "ACTIVE");
    var accounts = new AccountAccessClient(origin, "example");
    assertThat(accounts.lookup(user)).isEqualTo(AccountAccessClient.Access.UNAVAILABLE);
    assertThat(accounts.lookup(UUID.randomUUID()))
        .isEqualTo(AccountAccessClient.Access.UNAVAILABLE);
    assertThat(new AccountAccessClient(origin, "").lookup(user))
        .isEqualTo(AccountAccessClient.Access.UNAVAILABLE);
  }

  private void respond(UUID id, String status) {
    server.createContext(
        "/internal/v1/accounts/" + user + "/access-status",
        exchange -> {
          try (exchange) {
            if (!"Bearer example".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
              exchange.sendResponseHeaders(401, -1);
              return;
            }
            var body =
                """
                {"user_id":"%s","access_status":"%s"}
                """
                    .formatted(id, status)
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
          }
        });
  }
}
