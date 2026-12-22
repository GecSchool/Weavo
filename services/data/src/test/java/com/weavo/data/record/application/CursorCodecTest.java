package com.weavo.data.record.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.weavo.data.record.application.CursorCodec.Cursor;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class CursorCodecTest {
  private final CursorCodec codec = new CursorCodec("a".repeat(32));
  private final Cursor cursor = new Cursor("conditions", 7, null, Long.MAX_VALUE);

  @Test
  void restoresUrlSafeToken() {
    var token = codec.encode(cursor);
    assertThat(token).matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");
    assertThat(codec.decode(token)).isEqualTo(cursor);
  }

  @Test
  void rejectsForgedOrMalformedTokens() {
    var parts = codec.encode(cursor).split("\\.");
    var changed =
        new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8)
            .replace(":7", ":8");
    var forged =
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(changed.getBytes(StandardCharsets.UTF_8));
    var otherKey = new CursorCodec("b".repeat(32)).encode(cursor);
    for (var token :
        new String[] {
          "",
          ".",
          "abc",
          "가.나",
          parts[0],
          parts[0] + ".",
          "." + parts[1],
          forged + "." + parts[1],
          parts[0] + "." + parts[1] + ".x",
          otherKey
        }) assertThatIllegalArgumentException().as(token).isThrownBy(() -> codec.decode(token));
  }

  @Test
  void requiresLongSecretWithoutRevealingIt() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new CursorCodec("short-value"))
        .withMessageNotContaining("short-value");
  }
}
