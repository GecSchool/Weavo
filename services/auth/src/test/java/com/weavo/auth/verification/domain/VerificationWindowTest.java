package com.weavo.auth.verification.domain;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class VerificationWindowTest {
  private static final Instant ISSUED = Instant.parse("2026-11-01T00:00:00Z");

  @Test
  void acceptsTheFifthAttemptOnlyBeforeExpiry() {
    var window = new VerificationWindow(ISSUED, 4);
    assertTrue(window.allowsAttemptAt(ISSUED.plusSeconds(299)));
    assertFalse(window.allowsAttemptAt(ISSUED.plusSeconds(300)));
    assertFalse(new VerificationWindow(ISSUED, 5).allowsAttemptAt(ISSUED.plusSeconds(10)));
  }

  @Test
  void rejectsImpossibleTimingOrAttemptCount() {
    assertFalse(new VerificationWindow(ISSUED, 0).allowsAttemptAt(ISSUED.minusSeconds(1)));
    assertThrows(IllegalArgumentException.class, () -> new VerificationWindow(ISSUED, -1));
  }
}
