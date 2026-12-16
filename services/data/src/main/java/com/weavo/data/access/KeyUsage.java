package com.weavo.data.access;

import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

@Component
public class KeyUsage {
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
          local t = redis.call('TIME')
          local ms = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
          local previous = redis.call('GET', KEYS[1])
          if not previous or tonumber(previous) < ms then redis.call('SET', KEYS[1], ms) end
          return ms
          """,
          Long.class);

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
      redis.execute(LAST_USED, List.of("weavo:data:last-used:" + keyId));
    } catch (DataAccessException unavailable) {
      // Usage metadata is optional. Quota enforcement is not.
    }
  }
}
