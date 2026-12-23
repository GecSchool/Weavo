package com.weavo.auth.session.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.SignedJWT;
import com.weavo.auth.account.api.PublicKeysController;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class TokenIssuerTest {
  private static RSAKey key;
  private static String publicJwks;

  @BeforeAll
  static void createKey() throws JOSEException {
    key = new RSAKeyGenerator(2048).keyID("current").generate();
    publicJwks = new JWKSet(key.toPublicJWK()).toString();
  }

  private TokenIssuer issuer(String published, String signing, boolean ephemeral, String profile) {
    var environment = new MockEnvironment();
    environment.setActiveProfiles(profile);
    return new TokenIssuer(
        published, signing, ephemeral, "issuer", "api", Duration.ofMinutes(5), environment);
  }

  @Test
  void usesConfiguredSigningKeyAndPublishesOnlyThePublicPart() throws Exception {
    var tokens = issuer(publicJwks, key.toJSONString(), false, "prod");
    var user = UUID.randomUUID();
    var now = Instant.parse("2026-01-01T00:00:00Z");
    var jwt = SignedJWT.parse(tokens.issue(user, now));
    assertEquals(JWSAlgorithm.RS256, jwt.getHeader().getAlgorithm());
    assertEquals("current", jwt.getHeader().getKeyID());
    var published = JWKSet.parse(tokens.publicKeys()).getKeyByKeyId("current");
    assertFalse(published.isPrivate());
    assertTrue(jwt.verify(new RSASSAVerifier(published.toRSAKey())));
    var claims = jwt.getJWTClaimsSet();
    assertEquals(user.toString(), claims.getSubject());
    assertEquals("issuer", claims.getIssuer());
    assertEquals(List.of("api"), claims.getAudience());
    assertEquals(now, claims.getIssueTime().toInstant());
    assertEquals(now.plusSeconds(300), claims.getExpirationTime().toInstant());
  }

  @Test
  void rejectsInvalidOrUnpublishedSigningKeys() throws Exception {
    assertThrows(IllegalArgumentException.class, () -> issuer(publicJwks, "{", true, "local"));
    assertThrows(
        IllegalArgumentException.class, () -> issuer("", key.toJSONString(), true, "test"));
    assertThrows(
        IllegalArgumentException.class,
        () -> issuer(publicJwks, key.toPublicJWK().toJSONString(), false, "prod"));
    var other = new RSAKeyGenerator(2048).keyID(key.getKeyID()).generate();
    assertThrows(
        IllegalArgumentException.class,
        () -> issuer(publicJwks, other.toJSONString(), false, "prod"));
    var duplicates = new JWKSet(List.of(key.toPublicJWK(), key.toPublicJWK())).toString();
    assertThrows(IllegalArgumentException.class, () -> issuer(duplicates, "", false, "prod"));
  }

  @Test
  void verifiesAccessTokenWithPublishedKeysAlone() {
    var signer = issuer(publicJwks, key.toJSONString(), false, "prod");
    var verifier = issuer(publicJwks, "", false, "prod").accessTokenDecoder();
    var user = UUID.randomUUID();
    var token = signer.issue(user, Instant.now());
    assertEquals(user.toString(), verifier.decode(token).getSubject());
  }

  @Test
  void noSignerDoesNotPreventPublicKeyLookup() {
    var tokens = issuer(publicJwks, "", true, "test");
    assertEquals(200, new PublicKeysController(tokens).keys().getStatusCode().value());
    assertThrows(
        TokenIssuer.Unavailable.class, () -> tokens.issue(UUID.randomUUID(), Instant.now()));
  }

  @Test
  void temporaryKeysRequireExplicitOptInAndADevelopmentProfile() {
    for (var tokens : List.of(issuer("", "", false, "local"), issuer("", "", true, "prod"))) {
      assertEquals(503, new PublicKeysController(tokens).keys().getStatusCode().value());
      assertThrows(
          TokenIssuer.Unavailable.class, () -> tokens.issue(UUID.randomUUID(), Instant.now()));
    }
    assertFalse(issuer("", "", true, "local").publicKeys().isEmpty());
  }
}
