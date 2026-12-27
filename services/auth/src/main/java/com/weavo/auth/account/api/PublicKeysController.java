package com.weavo.auth.account.api;

import com.weavo.auth.session.infrastructure.TokenIssuer;
import com.weavo.http.ApiError;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PublicKeysController {
  private final Map<String, Object> publicKeys;

  public PublicKeysController(TokenIssuer tokens) {
    publicKeys = tokens.publicKeys();
  }

  @GetMapping("/auth/v1/jwks")
  public ResponseEntity<?> keys() {
    if (publicKeys.isEmpty())
      return ResponseEntity.status(503)
          .body(ApiError.of("JWKS_UNAVAILABLE", "검증 키가 설정되지 않았습니다.", true));
    return ResponseEntity.ok(publicKeys);
  }
}
