package com.weavo.data.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

class KeyUsageOutageTest {
  @Test
  void hidesLastUseButStillFailsQuotaWhenRedisIsDown() {
    var connections = new LettuceConnectionFactory("127.0.0.1", 1);
    connections.afterPropertiesSet();
    connections.start();
    try {
      var usage = new KeyUsage(new StringRedisTemplate(connections));
      var id = UUID.randomUUID();
      usage.recordUse(id);
      assertThat(usage.lastUsed(List.of(id))).isEmpty();
      assertThatThrownBy(() -> usage.retryAfterSeconds(id)).isInstanceOf(DataAccessException.class);
    } finally {
      connections.destroy();
    }
  }
}
