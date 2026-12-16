package com.weavo.testing;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentLinkedQueue;

/** 한 테스트 전용 로컬 HTTP 대역. 자격 증명 원문을 기록하지 않는다. */
public final class HttpStub implements AutoCloseable {
  private record Reply(String method, String path, int status, String body) {}

  private final ConcurrentLinkedQueue<Reply> replies = new ConcurrentLinkedQueue<>();
  private final HttpServer server;
  private volatile boolean unexpected;

  public HttpStub() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          try (exchange) {
            var reply = replies.poll();
            if (reply == null
                || !reply.method().equals(exchange.getRequestMethod())
                || !reply.path().equals(exchange.getRequestURI().toString())) {
              unexpected = true;
              exchange.sendResponseHeaders(400, -1);
              return;
            }
            byte[] data = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(reply.status(), data.length);
            exchange.getResponseBody().write(data);
          }
        });
    server.start();
  }

  public URI origin() {
    return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
  }

  public void expect(String method, String path, int status, String body) {
    replies.add(new Reply(method, path, status, body));
  }

  @Override
  public void close() {
    server.stop(0);
    if (unexpected || !replies.isEmpty())
      throw new AssertionError("Unexpected HTTP exchange or missing requests");
  }
}
