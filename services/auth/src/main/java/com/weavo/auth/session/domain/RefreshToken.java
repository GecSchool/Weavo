package com.weavo.auth.session.domain;

import static java.nio.charset.StandardCharsets.US_ASCII;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class RefreshToken {
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final Base64.Encoder URL = Base64.getUrlEncoder().withoutPadding();
  private static final Pattern COOKIE = Pattern.compile("[A-Za-z0-9_-]{43}");
  private final String value;

  public RefreshToken() {
    byte[] bytes = new byte[32];
    RANDOM.nextBytes(bytes);
    value = URL.encodeToString(bytes);
  }

  private RefreshToken(String value) {
    this.value = value;
  }

  public static Optional<RefreshToken> fromCookie(String value) {
    if (value == null || !COOKIE.matcher(value).matches()) return Optional.empty();
    return Optional.of(new RefreshToken(value));
  }

  public boolean matchesCsrf(String supplied) {
    return supplied != null
        && MessageDigest.isEqual(csrf().getBytes(US_ASCII), supplied.getBytes(US_ASCII));
  }

  public String cookieValue() {
    return value;
  }

  public String hash() {
    try {
      return HexFormat.of()
          .formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(US_ASCII)));
    } catch (GeneralSecurityException ex) {
      throw new IllegalStateException(ex);
    }
  }

  // 쿠키마다 다른 CSRF 값을 만들고 원문이나 CSRF 값을 DB에 남기지 않는다.
  public String csrf() {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(value.getBytes(US_ASCII), "HmacSHA256"));
      return URL.encodeToString(mac.doFinal("weavo:csrf:v1".getBytes(US_ASCII)));
    } catch (GeneralSecurityException ex) {
      throw new IllegalStateException(ex);
    }
  }
}
