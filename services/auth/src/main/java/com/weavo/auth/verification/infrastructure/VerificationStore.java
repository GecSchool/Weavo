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
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Repository;

/** 목적과 이메일별 키에서 번호를 증명으로 교체한다. 재시도는 Redis의 만료 시간을 연장하지 않는다. */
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
          if ARGV[5] ~= '' then redis.call('HSET', KEYS[1], 'owner', ARGV[5]) end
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
          redis.call('HDEL', KEYS[1], 'code', 'failures')
          redis.call('HSET', KEYS[1], 'proof', ARGV[2])
          redis.call('EXPIRE', KEYS[1], ARGV[4])
          return 1
          """);

  private static final DefaultRedisScript<String> CONSUME =
      new DefaultRedisScript<>(
          """
          if redis.call('HGET', KEYS[1], 'proof') ~= ARGV[1] then return nil end
          local owner = redis.call('HGET', KEYS[1], 'owner') or ''
          redis.call('DEL', KEYS[1])
          return owner
          """,
          String.class);

  private final StringRedisTemplate redis;
  private final Duration resendInterval;

  public VerificationStore(
      StringRedisTemplate redis,
      @Value("${weavo.verification.resend-interval:30s}") Duration resendInterval) {
    this.redis = redis;
    this.resendInterval = resendInterval;
  }

  public boolean issue(String key, String attempt, String codeHash) {
    return issue(key, attempt, codeHash, "");
  }

  public boolean issue(String key, String attempt, String codeHash, String owner) {
    return Long.valueOf(1)
        .equals(
            redis.execute(
                ISSUE,
                List.of(key, key + ":cooldown"),
                attempt,
                codeHash,
                Long.toString(CODE_TTL.toSeconds()),
                Long.toString(resendInterval.toMillis()),
                owner));
  }

  public boolean pending(String key, String attempt) {
    return attempt.equals(redis.opsForHash().get(key, "pending"));
  }

  public boolean finishDelivery(String key, String attempt, boolean accepted) {
    return Long.valueOf(1)
        .equals(
            redis.execute(
                FINISH_DELIVERY, List.of(key), attempt, accepted ? "accepted" : "failed"));
  }

  public boolean confirm(String key, String codeHash, String proofHash) {
    return Long.valueOf(1)
        .equals(
            redis.execute(
                CONFIRM,
                List.of(key),
                codeHash,
                proofHash,
                Integer.toString(MAX_ATTEMPTS),
                Long.toString(PROOF_TTL.toSeconds())));
  }

  /** 소비 실패는 Optional.empty(), 가입은 빈 문자열, 초기화는 발급 당시 계정 ID를 반환한다. */
  public Optional<String> consume(String key, String proofHash) {
    return Optional.ofNullable(redis.execute(CONSUME, List.of(key), proofHash));
  }

  public static String signupKey(String email) {
    return key("signup", email);
  }

  public static String resetKey(String email) {
    return key("reset", email);
  }

  private static String key(String purpose, String email) {
    try {
      byte[] id = MessageDigest.getInstance("SHA-256").digest(email.getBytes(UTF_8));
      return "weavo:auth:verification:" + purpose + ":{" + HexFormat.of().formatHex(id) + "}";
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static DefaultRedisScript<Long> script(String text) {
    return new DefaultRedisScript<>(text, Long.class);
  }
}
