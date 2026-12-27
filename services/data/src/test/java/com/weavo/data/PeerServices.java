package com.weavo.data;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.test.context.DynamicPropertyRegistry;

/** Auth 공개키와 Control 권한 확인의 로컬 대역. 모든 프로젝트 접근을 허용하고 Auth 호출을 센다. */
public final class PeerServices implements AutoCloseable {
  private final AtomicInteger jwksReads = new AtomicInteger();
  private final AtomicInteger otherAuthCalls = new AtomicInteger();
  private final RSAKey key;
  private final HttpServer server;

  public PeerServices() throws IOException, JOSEException {
    key = new RSAKeyGenerator(2048).keyID("example").generate();
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          try (exchange) {
            var path = exchange.getRequestURI().getPath();
            String body;
            if (path.equals("/auth/v1/jwks")) {
              jwksReads.incrementAndGet();
              body = new JWKSet(key.toPublicJWK()).toString();
            } else if (path.matches("/internal/v1/projects/[^/]+/access")) {
              body = "{\"project_id\":\"" + path.split("/")[4] + "\",\"allowed\":true}";
            } else {
              otherAuthCalls.incrementAndGet();
              exchange.sendResponseHeaders(404, -1);
              return;
            }
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
          }
        });
    server.start();
  }

  public void register(DynamicPropertyRegistry registry) {
    var origin = "http://127.0.0.1:" + server.getAddress().getPort();
    registry.add("weavo.auth.origin", () -> origin);
    registry.add("weavo.control.origin", () -> origin);
    registry.add("weavo.service-token", () -> "test-service");
  }

  public String bearerToken() throws JOSEException {
    var claims =
        new JWTClaimsSet.Builder()
            .subject(UUID.randomUUID().toString())
            .issuer("weavo-auth")
            .audience("weavo-api")
            .expirationTime(Date.from(Instant.now().plusSeconds(300)))
            .build();
    var jwt =
        new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
    jwt.sign(new RSASSASigner(key));
    return "Bearer " + jwt.serialize();
  }

  public int jwksReads() {
    return jwksReads.get();
  }

  public int otherAuthCalls() {
    return otherAuthCalls.get();
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
