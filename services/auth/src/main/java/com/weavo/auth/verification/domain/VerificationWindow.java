package com.weavo.auth.verification.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/** 가입·초기화 번호의 유효 범위. Redis에서 같은 발급 건을 원자적으로 확인할 때 사용한다. */
public record VerificationWindow(Instant issuedAt, int failedAttempts) {
  public static final Duration CODE_TTL = Duration.ofMinutes(5);
  public static final Duration PROOF_TTL = Duration.ofMinutes(10);
  public static final int MAX_ATTEMPTS = 5;

  public VerificationWindow {
    Objects.requireNonNull(issuedAt);
    if (failedAttempts < 0) throw new IllegalArgumentException("Negative attempt count");
  }

  public boolean allowsAttemptAt(Instant now) {
    return failedAttempts < MAX_ATTEMPTS
        && !now.isBefore(issuedAt)
        && now.isBefore(issuedAt.plus(CODE_TTL));
  }
}
