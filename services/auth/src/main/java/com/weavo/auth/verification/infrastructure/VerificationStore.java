package com.weavo.auth.verification.infrastructure;

import static com.weavo.auth.verification.domain.VerificationWindow.CODE_TTL;
import static com.weavo.auth.verification.domain.VerificationWindow.MAX_ATTEMPTS;
import static com.weavo.auth.verification.domain.VerificationWindow.PROOF_TTL;
import static java.nio.charset.StandardCharsets.UTF_8;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Repository;

/** 가입 번호와 증명을 한 키에서 교체한다. Redis의 만료 시간은 재시도로 연장하지 않는다. */
@Repository
public class VerificationStore {
  private static final DefaultRedisScript<Long> ISSUE =
      script(
          """
          if tonumber(ARGV[4]) > 0 and not redis.call('SET', KEYS[2], ARGV[1], 'NX', 'PX', ARGV[4]) then
            return 0
          end
          redis.call('DEL', KEYS[1])
          redis.call('HSET', KEYS[1], 'pending', ARGV[1], 'code', ARGV[2])
          redis.call('EXPIRE', KEYS[1], ARGV[3])
          return 1
          """);

  private static final DefaultRedisScript<Long> FINISH_DELIVERY =
      script(
          """
          if redis.call('HGET', KEYS[1], 'pending') ~= ARGV[1] then return 0 end
          if ARGV[2] == 'accepted' then
            redis.call('HDEL', KEYS[1], 'pending')
          else
            redis.call('DEL', KEYS[1])
          end
          return 1
          """);

  private static final DefaultRedisScript<Long> CONFIRM =
      script(
          """
          local stored = redis.call('HGET', KEYS[1], 'code')
          if not stored or redis.call('HEXISTS', KEYS[1], 'pending') == 1 then return 0 end
          if stored ~= ARGV[1] then
            if redis.call('HINCRBY', KEYS[1], 'failures', 1) >= tonumber(ARGV[3]) then
              redis.call('DEL', KEYS[1])
            end
            return 0
          end
          redis.call('DEL', KEYS[1])
          redis.call('HSET', KEYS[1], 'proof', ARGV[2])
          redis.call('EXPIRE', KEYS[1], ARGV[4])
          return 1
          """);

  private static final DefaultRedisScript<Long> CONSUME =
      script(
          """
          if redis.call('HGET', KEYS[1], 'proof') ~= ARGV[1] then return 0 end
          return redis.call('DEL', KEYS[1])
          """);

  private final StringRedisTemplate redis;
  private final Duration resendInterval;

  public VerificationStore(
      StringRedisTemplate redis,
      @Value("${weavo.verification.resend-interval:30s}") Duration resendInterval) {
    this.redis = redis;
    this.resendInterval = resendInterval;
  }

  public boolean issue(String email, String attempt, String codeHash) {
    String key = signupKey(email);
    return Long.valueOf(1)
        .equals(
            redis.execute(
                ISSUE,
                List.of(key, key + ":cooldown"),
                attempt,
                codeHash,
                Long.toString(CODE_TTL.toSeconds()),
                Long.toString(resendInterval.toMillis())));
  }

  public boolean finishDelivery(String email, String attempt, boolean accepted) {
    return Long.valueOf(1)
        .equals(
            redis.execute(
                FINISH_DELIVERY,
                List.of(signupKey(email)),
                attempt,
                accepted ? "accepted" : "failed"));
  }

  public boolean confirm(String email, String codeHash, String proofHash) {
    return Long.valueOf(1)
        .equals(
            redis.execute(
                CONFIRM,
                List.of(signupKey(email)),
                codeHash,
                proofHash,
                Integer.toString(MAX_ATTEMPTS),
                Long.toString(PROOF_TTL.toSeconds())));
  }

  public boolean consume(String email, String proofHash) {
    return Long.valueOf(1).equals(redis.execute(CONSUME, List.of(signupKey(email)), proofHash));
  }

  public static String signupKey(String email) {
    try {
      byte[] id = MessageDigest.getInstance("SHA-256").digest(email.getBytes(UTF_8));
      return "weavo:auth:verification:signup:{" + HexFormat.of().formatHex(id) + "}";
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static DefaultRedisScript<Long> script(String text) {
    return new DefaultRedisScript<>(text, Long.class);
  }
}
