package com.weavo.data.access;

import static org.assertj.core.api.Assertions.assertThat;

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
  void enforcesSixtyPerKeyAndKeepsMaximumTimestamp(
      @Autowired StringRedisTemplate redis, @Autowired KeyUsage usage) {
    var id = UUID.randomUUID();
    var other = UUID.randomUUID();
    var last = "weavo:data:last-used:" + id;
    try {
      for (int i = 0; i < 60; i++) assertThat(usage.retryAfterSeconds(id)).isZero();
      assertThat(usage.retryAfterSeconds(id)).isBetween(1L, 60L);
      assertThat(usage.retryAfterSeconds(other)).isZero();
      usage.recordUse(id);
      assertThat(redis.opsForValue().get(last)).isNotBlank();
      redis.opsForValue().set(last, "9999999999999");
      usage.recordUse(id);
      assertThat(redis.opsForValue().get(last)).isEqualTo("9999999999999");
    } finally {
      redis.delete(java.util.List.of(last, "weavo:data:limit:" + id, "weavo:data:limit:" + other));
    }
  }
}
