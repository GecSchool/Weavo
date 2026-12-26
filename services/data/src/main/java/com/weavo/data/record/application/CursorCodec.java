package com.weavo.data.record.application;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** 목록의 다음 위치를 서명한 불투명 문자열로 바꾼다. */
@Component
public class CursorCodec {
  private static final String ALGORITHM = "HmacSHA256";
  private static final int MIN_SECRET_BYTES = 32;
  private static final JsonMapper JSON = JsonMapper.shared();

  /**
   * conditions는 필터·정렬 조건의 해시다. mappingRevision은 source_id 조건이 있을 때만 있다. 정렬값은 넣지 않는다. 긴 문자열이면 주소 길이
   * 한도를 넘으므로 revision이 같을 때 마지막 레코드에서 다시 읽는다.
   */
  public record Cursor(
      String conditions, long datasetRevision, Long mappingRevision, long lastRecordId) {}

  private final SecretKeySpec key;

  public CursorCodec(@Value("${weavo.cursor.secret}") String secret) {
    var bytes = secret.getBytes(StandardCharsets.UTF_8);
    if (bytes.length < MIN_SECRET_BYTES)
      throw new IllegalArgumentException("WEAVO_CURSOR_SECRET must be at least 32 bytes");
    key = new SecretKeySpec(bytes, ALGORITHM);
  }

  public String encode(Cursor cursor) {
    var payload = JSON.writeValueAsBytes(cursor);
    var encoder = Base64.getUrlEncoder().withoutPadding();
    return encoder.encodeToString(payload) + "." + encoder.encodeToString(sign(payload));
  }

  /** 형식이나 서명이 틀리면 IllegalArgumentException이다. */
  public Cursor decode(String token) {
    var parts = token.split("\\.", -1);
    if (parts.length != 2) throw new IllegalArgumentException("Invalid cursor");
    var payload = Base64.getUrlDecoder().decode(parts[0]);
    if (!MessageDigest.isEqual(sign(payload), Base64.getUrlDecoder().decode(parts[1])))
      throw new IllegalArgumentException("Invalid cursor");
    try {
      return JSON.readValue(payload, Cursor.class);
    } catch (JacksonException outdated) {
      throw new IllegalArgumentException("Invalid cursor");
    }
  }

  private byte[] sign(byte[] payload) {
    try {
      var mac = Mac.getInstance(ALGORITHM);
      mac.init(key);
      return mac.doFinal(payload);
    } catch (GeneralSecurityException unsupported) {
      throw new IllegalStateException(unsupported);
    }
  }
}
