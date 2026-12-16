package com.weavo.auth.account;

import static org.assertj.core.api.Assertions.assertThat;

import com.weavo.auth.account.application.AccountStatusService;
import com.weavo.http.AccountAccessKey;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
@EnabledIfEnvironmentVariable(named = "WEAVO_TEST_REDIS_PORT", matches = "[0-9]+")
class AccountCacheTest {
  @Test
  void withdrawalReplacesExistingGrantAndRejectsLateFill(
      @Autowired AccountStatusService service,
      @Autowired JdbcClient db,
      @Autowired StringRedisTemplate redis) {
    var user = UUID.randomUUID();
    var key = AccountAccessKey.forUser(user);
    db.sql("INSERT INTO account VALUES (?,?,'hash','user','ACTIVE')")
        .param(user)
        .param(user + "@example.org")
        .update();
    try {
      service.lookup(user);
      assertThat(redis.opsForValue().get(key)).isEqualTo("ACTIVE");
      assertThat(redis.getExpire(key)).isBetween(1L, 60L);
      service.beginWithdrawal(user);
      assertThat(redis.opsForValue().setIfAbsent(key, "ACTIVE", Duration.ofSeconds(60))).isFalse();
      assertThat(redis.opsForValue().get(key)).isEqualTo("WITHDRAWING");
      redis.delete(key);
      assertThat(service.lookup(user)).isEqualTo(AccountStatusService.Status.WITHDRAWING);
      assertThat(redis.opsForValue().get(key)).isEqualTo("WITHDRAWING");
    } finally {
      redis.delete(key);
    }
  }
}
