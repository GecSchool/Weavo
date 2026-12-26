package com.weavo.data.access;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

@Component
public class KeyUsage {
  private static final Logger LOG = LoggerFactory.getLogger(KeyUsage.class);
  private static final DefaultRedisScript<Long> LIMIT =
      new DefaultRedisScript<>(
          """
          local n = redis.call('INCR', KEYS[1])
          if n == 1 then redis.call('EXPIRE', KEYS[1], 60) end
          local ttl = redis.call('PTTL', KEYS[1])
          if ttl < 0 then return -1 end
          if n > 60 then return math.max(1, math.ceil(ttl / 1000)) end
          return 0
          """,
          Long.class);

  private static final DefaultRedisScript<Long> LAST_USED =
      new DefaultRedisScript<>(
          """
          local previous = redis.call('GET', KEYS[1])
          if not previous or previous < ARGV[1] then redis.call('SET', KEYS[1], ARGV[1]) end
          return 1
          """,
          Long.class);

  // 자릿수가 고정된 UTC 시각이라 문자열 순서가 시간 순서와 같다.
  private static final DateTimeFormatter UTC_MILLIS =
      new DateTimeFormatterBuilder().appendInstant(3).toFormatter();

  private final StringRedisTemplate redis;

  public KeyUsage(StringRedisTemplate redis) {
    this.redis = redis;
  }

  public long retryAfterSeconds(UUID keyId) {
    Long delay = redis.execute(LIMIT, List.of("weavo:data:limit:" + keyId));
    if (delay == null || delay < 0) throw new DataRetrievalFailureException("Missing key quota");
    return delay;
  }

  public void recordUse(UUID keyId) {
    try {
      redis.execute(LAST_USED, List.of(lastUsedKey(keyId)), UTC_MILLIS.format(Instant.now()));
    } catch (DataAccessException unavailable) {
      // Usage metadata is optional. Quota enforcement is not.
    }
  }

  /** 사용 이력이 없거나 확인할 수 없는 키는 결과에서 빠진다. */
  public Map<UUID, Instant> lastUsed(List<UUID> keyIds) {
    if (keyIds.isEmpty()) return Map.of();
    try {
      var values =
          redis.opsForValue().multiGet(keyIds.stream().map(KeyUsage::lastUsedKey).toList());
      var result = new HashMap<UUID, Instant>();
      for (int i = 0; i < keyIds.size(); i++) {
        if (values.get(i) == null) continue;
        try {
          result.put(keyIds.get(i), Instant.parse(values.get(i)));
        } catch (DateTimeParseException invalid) {
          LOG.warn("API key usage invalid key_id={}", keyIds.get(i));
        }
      }
      return result;
    } catch (DataAccessException unavailable) {
      LOG.warn("API key usage unavailable cause={}", unavailable.getClass().getSimpleName());
      return Map.of();
    }
  }

  private static String lastUsedKey(UUID keyId) {
    return "api-key:last-used:" + keyId;
  }
}
