package com.weavo.auth.session.infrastructure;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyOperation;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.weavo.http.WebApiSecurity;
import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;

@Component
public class TokenIssuer {
  private final String issuer;
  private final String audience;
  private final Duration ttl;
  private final JWKSet publicKeys;
  private final JWSHeader header;
  private final RSASSASigner signer;

  public TokenIssuer(
      @Value("${weavo.auth.public-jwks}") String publicJwks,
      @Value("${weavo.auth.signing-jwk}") String signingJwk,
      @Value("${weavo.auth.ephemeral-signing-key:false}") boolean ephemeral,
      @Value("${weavo.auth.issuer}") String issuer,
      @Value("${weavo.auth.audience}") String audience,
      @Value("${weavo.auth.access-ttl}") Duration ttl,
      Environment environment) {
    if (issuer.isBlank() || audience.isBlank() || ttl.toSeconds() < 1) {
      throw new IllegalArgumentException("Configure an issuer, audience and positive access TTL");
    }
    this.issuer = issuer;
    this.audience = audience;
    this.ttl = ttl;
    try {
      RSAKey key;
      if (publicJwks.isBlank()
          && signingJwk.isBlank()
          && ephemeral
          && environment.matchesProfiles("local", "test")) {
        key = new RSAKeyGenerator(2048).keyID(UUID.randomUUID().toString()).generate();
        publicKeys = new JWKSet(key.toPublicJWK());
      } else {
        publicKeys = parsePublicKeys(publicJwks);
        key = signingJwk.isBlank() ? null : RSAKey.parse(signingJwk);
      }
      if (key == null) {
        header = null;
        signer = null;
        return;
      }
      if (!key.isPrivate()
          || !usable(key, KeyOperation.SIGN)
          || !(publicKeys.getKeyByKeyId(key.getKeyID()) instanceof RSAKey published)
          || !key.getModulus().equals(published.getModulus())
          || !key.getPublicExponent().equals(published.getPublicExponent())) {
        throw new IllegalArgumentException("Signing key must match a published RSA key");
      }
      header =
          new JWSHeader.Builder(JWSAlgorithm.RS256)
              .type(JOSEObjectType.JWT)
              .keyID(key.getKeyID())
              .build();
      signer = new RSASSASigner(key);
      // Check the private material as well as the public parameters before accepting logins.
      byte[] probe = new byte[32];
      if (!new RSASSAVerifier(published).verify(header, probe, signer.sign(header, probe))) {
        throw new IllegalArgumentException("Inconsistent RSA key pair");
      }
    } catch (ParseException | JOSEException | IllegalArgumentException invalid) {
      // A parser error may contain part of the input JWK.
      throw new IllegalArgumentException("Invalid Auth signing key or public JWKS");
    }
  }

  private static JWKSet parsePublicKeys(String json) throws ParseException {
    if (json.isBlank()) return new JWKSet();
    var keys = JWKSet.parse(json).getKeys();
    if (keys.isEmpty()
        || keys.stream()
            .anyMatch(k ->
                !(k instanceof RSAKey rsa) || k.isPrivate() || !usable(rsa, KeyOperation.VERIFY))
        || keys.stream().map(k -> k.getKeyID()).distinct().count() != keys.size()) {
      throw new IllegalArgumentException("Configure distinct public RSA keys with kid");
    }
    return new JWKSet(keys).toPublicJWKSet();
  }

  private static boolean usable(RSAKey key, KeyOperation operation) {
    return key.size() >= 2048
        && key.getKeyID() != null
        && !key.getKeyID().isBlank()
        && (key.getAlgorithm() == null || JWSAlgorithm.RS256.equals(key.getAlgorithm()))
        && (key.getKeyUse() == null || KeyUse.SIGNATURE.equals(key.getKeyUse()))
        && (key.getKeyOperations() == null || key.getKeyOperations().contains(operation));
  }

  public Map<String, Object> publicKeys() {
    return publicKeys.size() == 0 ? Map.of() : publicKeys.toJSONObject();
  }

  public JwtDecoder accessTokenDecoder() {
    if (publicKeys.size() == 0) {
      return token -> {
        throw new JwtException("Auth public keys unavailable");
      };
    }
    // Auth는 자신이 게시하는 공개키로 검증하므로 자체 JWKS 엔드포인트를 호출하지 않는다.
    var decoder =
        NimbusJwtDecoder.withJwkSource((selector, context) -> selector.select(publicKeys)).build();
    decoder.setJwtValidator(WebApiSecurity.accessTokenValidator(issuer, audience));
    return decoder;
  }

  public String issue(UUID userId, Instant issuedAt) {
    if (signer == null) throw new Unavailable();
    var claims =
        new JWTClaimsSet.Builder()
            .subject(userId.toString())
            .issuer(issuer)
            .audience(audience)
            .issueTime(Date.from(issuedAt))
            .expirationTime(Date.from(issuedAt.plus(ttl)))
            .jwtID(UUID.randomUUID().toString())
            .build();
    var jwt = new SignedJWT(header, claims);
    try {
      jwt.sign(signer);
      return jwt.serialize();
    } catch (JOSEException failed) {
      throw new Unavailable();
    }
  }

  public static final class Unavailable extends RuntimeException {}
}
