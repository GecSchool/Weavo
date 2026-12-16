package com.weavo.auth.account.api;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.weavo.http.ApiError;
import java.text.ParseException;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PublicKeysController {
  private final Map<String, Object> publicKeys;

  public PublicKeysController(@Value("${weavo.auth.public-jwks}") String json) {
    if (json.isBlank()) {
      publicKeys = Map.of();
      return;
    }
    try {
      var keys = JWKSet.parse(json).getKeys();
      if (keys.isEmpty()
          || keys.stream()
              .anyMatch(k ->
                  !(k instanceof RSAKey)
                      || k.isPrivate()
                      || k.size() < 2048
                      || k.getKeyID() == null
                      || k.getKeyID().isBlank())
          || keys.stream().map(k -> k.getKeyID()).distinct().count() != keys.size())
        throw new IllegalArgumentException("Configure distinct public RSA keys with kid");
      publicKeys = new JWKSet(keys).toPublicJWKSet().toJSONObject();
    } catch (ParseException invalid) {
      throw new IllegalArgumentException("Invalid public JWKS");
    }
  }

  @GetMapping("/auth/v1/jwks")
  public ResponseEntity<?> keys() {
    if (publicKeys.isEmpty())
      return ResponseEntity.status(503)
          .body(ApiError.of("JWKS_UNAVAILABLE", "검증 키가 설정되지 않았습니다.", true));
    return ResponseEntity.ok(publicKeys);
  }
}
