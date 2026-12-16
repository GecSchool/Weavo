package com.weavo.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtException;

class WebApiSecurityTest {
  @Test
  void reusesPublicKeyButValidatesEverySignatureAndRequiredClaims() throws Exception {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    var key = new RSAKeyGenerator(2048).keyID("example").generate();
    var reads = new AtomicInteger();
    server.createContext(
        "/auth/v1/jwks",
        exchange -> {
          try (exchange) {
            reads.incrementAndGet();
            var body = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
          }
        });
    server.start();
    try {
      var decoder =
          new WebApiSecurity()
              .jwtDecoder(
                  URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                  "weavo-auth",
                  "weavo-api");
      var subject = UUID.randomUUID().toString();
      var expires = Date.from(Instant.now().plusSeconds(120));
      for (int i = 0; i < 2; i++)
        assertThat(decoder.decode(signed(key, subject, expires)).getSubject()).isEqualTo(subject);
      assertThat(reads.get()).isOne();
      var other = new RSAKeyGenerator(2048).keyID("example").generate();
      assertThatThrownBy(() -> decoder.decode(signed(other, subject, expires)))
          .isInstanceOf(JwtException.class);
      assertThatThrownBy(() -> decoder.decode(signed(key, subject, null)))
          .isInstanceOf(JwtException.class);
      assertThatThrownBy(() -> decoder.decode(signed(key, "invalid", expires)))
          .isInstanceOf(JwtException.class);
    } finally {
      server.stop(0);
    }
  }

  private static String signed(RSAKey key, String subject, Date expires) throws Exception {
    var claims =
        new JWTClaimsSet.Builder()
            .subject(subject)
            .issuer("weavo-auth")
            .audience("weavo-api")
            .expirationTime(expires)
            .build();
    var jwt =
        new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
    jwt.sign(new RSASSASigner(key));
    return jwt.serialize();
  }
}
