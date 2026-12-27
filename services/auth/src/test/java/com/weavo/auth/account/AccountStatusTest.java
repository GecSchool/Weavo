package com.weavo.auth.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.weavo.auth.account.application.AccountStatusService;
import com.weavo.auth.session.infrastructure.TokenIssuer;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = "weavo.control.token=from-control")
@AutoConfigureMockMvc
@Transactional
class AccountStatusTest {
  @Autowired MockMvc mvc;
  @Autowired JdbcClient db;
  @Autowired AccountStatusService accounts;
  @MockitoBean StringRedisTemplate redis;
  private final UUID user = UUID.randomUUID();
  private final String path = "/internal/v1/accounts/" + user + "/access-status";

  @DynamicPropertySource
  static void publicKeys(DynamicPropertyRegistry properties) throws Exception {
    var key = new RSAKeyGenerator(2048).keyID("auth-test").generate();
    properties.add("weavo.auth.public-jwks", () -> new JWKSet(key.toPublicJWK()).toString());
  }

  @Test
  void publishesOnlyPublicKeysAndRejectsPrivateConfiguration() throws Exception {
    mvc.perform(get("/auth/v1/jwks"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.keys[0].kid").value("auth-test"))
        .andExpect(jsonPath("$.keys[0].d").doesNotExist());
    var key = new RSAKeyGenerator(2048).keyID("private").generate();
    String json = new JWKSet(key).toString(false);
    assertThatThrownBy(() ->
            new TokenIssuer(
                json,
                "",
                false,
                "weavo-auth",
                "weavo-api",
                Duration.ofMinutes(5),
                new MockEnvironment()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void onlyControlCanReadStatusEvenOnCacheOutage() throws Exception {
    when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("offline"));
    mvc.perform(get(path)).andExpect(status().isUnauthorized());
    mvc.perform(get(path).header("Authorization", "Bearer from-data"))
        .andExpect(status().isUnauthorized());
    check("DELETED");
    createAccount();
    check("ACTIVE");
    org.mockito.Mockito.reset(redis);
    org.mockito.Mockito.doReturn(
            org.mockito.Mockito.mock(org.springframework.data.redis.core.ValueOperations.class))
        .when(redis)
        .opsForValue();
    accounts.beginWithdrawal(user);
    check("WITHDRAWING");
    assertThat(
            db.sql("SELECT revoked_at IS NOT NULL FROM refresh_session WHERE user_id=?")
                .param(user)
                .query(Boolean.class)
                .single())
        .isTrue();
  }

  @Test
  void refusesToStartWithdrawalIfGrantMayRemain() {
    createAccount();
    when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("offline"));
    assertThatThrownBy(() -> accounts.beginWithdrawal(user))
        .isInstanceOf(RedisConnectionFailureException.class);
    assertThat(
            db.sql("SELECT account_status FROM account WHERE user_id=?")
                .param(user)
                .query(String.class)
                .single())
        .isEqualTo("ACTIVE");
  }

  private void createAccount() {
    db.sql("INSERT INTO account VALUES (?, ?, 'hash', 'test', 'ACTIVE')")
        .param(user)
        .param(user + "@example.org")
        .update();
    db.sql(
            "INSERT INTO refresh_session VALUES (gen_random_uuid(),?, ?,now()+interval '1 day',NULL)")
        .param(user)
        .param(user.toString())
        .update();
  }

  private void check(String statusValue) throws Exception {
    mvc.perform(get(path).header("Authorization", "Bearer from-control"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.access_status").value(statusValue))
        .andExpect(jsonPath("$.user_id").value(user.toString()));
  }
}
