package com.weavo.data.access;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;

@SpringBootTest
@EnabledIfEnvironmentVariable(named = "WEAVO_TEST_REDIS_PORT", matches = "[0-9]+")
class KeyUsageTest {
  @Test
  void omitsOnlyTheKeyWithInvalidTimestamp(
      @Autowired StringRedisTemplate redis, @Autowired KeyUsage usage) {
    var valid = UUID.randomUUID();
    var invalid = UUID.randomUUID();
    try {
      usage.recordUse(valid);
      redis.opsForValue().set("api-key:last-used:" + invalid, "invalid");
      assertThat(usage.lastUsed(List.of(invalid, valid))).containsOnlyKeys(valid);
    } finally {
      redis.delete(List.of("api-key:last-used:" + valid, "api-key:last-used:" + invalid));
    }
  }

  @Test
  void enforcesSixtyPerKeyAndKeepsMaximumTimestamp(
      @Autowired StringRedisTemplate redis, @Autowired KeyUsage usage) {
    var id = UUID.randomUUID();
    var other = UUID.randomUUID();
    var last = "api-key:last-used:" + id;
    try {
      for (int i = 0; i < 60; i++) assertThat(usage.retryAfterSeconds(id)).isZero();
      assertThat(usage.retryAfterSeconds(id)).isBetween(1L, 60L);
      assertThat(usage.retryAfterSeconds(other)).isZero();
      usage.recordUse(id);
      assertThat(redis.opsForValue().get(last))
          .matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z");
      redis.opsForValue().set(last, "2000-01-01T00:00:00.000Z");
      usage.recordUse(id);
      assertThat(usage.lastUsed(List.of(id)).get(id)).isAfter("2000-01-01T00:00:00Z");
      redis.opsForValue().set(last, "2999-01-01T00:00:00.000Z");
      usage.recordUse(id);
      assertThat(usage.lastUsed(List.of(id, other)))
          .isEqualTo(Map.of(id, Instant.parse("2999-01-01T00:00:00Z")));
    } finally {
      redis.delete(List.of(last, "weavo:data:limit:" + id, "weavo:data:limit:" + other));
    }
  }
}
