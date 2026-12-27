package com.weavo.auth.account.application;

import com.weavo.http.AccountAccessKey;
import java.time.Duration;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountStatusService {
  public enum Status {
    ACTIVE,
    WITHDRAWING,
    DELETED
  }

  private final JdbcClient db;
  private final StringRedisTemplate redis;

  public AccountStatusService(JdbcClient db, StringRedisTemplate redis) {
    this.db = db;
    this.redis = redis;
  }

  @Transactional
  public Status lookup(UUID userId) {
    // A withdrawal cannot invalidate the entry until this read has finished publishing it.
    var state =
        db.sql("SELECT account_status FROM account WHERE user_id=? FOR SHARE")
            .param(userId)
            .query(String.class)
            .optional()
            .orElse("DELETED");
    var status =
        switch (state) {
          case "ACTIVE" -> Status.ACTIVE;
          case "WITHDRAWING" -> Status.WITHDRAWING;
          case "DELETED" -> Status.DELETED;
          default -> throw new DataRetrievalFailureException("Unknown account status");
        };
    try {
      redis
          .opsForValue()
          .setIfAbsent(AccountAccessKey.forUser(userId), status.name(), Duration.ofSeconds(60));
    } catch (DataAccessException unavailable) {
      // The locked database read remains authoritative when Redis is unavailable.
    }
    return status;
  }

  @Transactional
  public boolean beginWithdrawal(UUID userId) {
    var state =
        db.sql("SELECT account_status FROM account WHERE user_id=? FOR UPDATE")
            .param(userId)
            .query(String.class)
            .optional()
            .orElse("DELETED");
    if ("WITHDRAWING".equals(state)) return false;
    if (!"ACTIVE".equals(state)) throw new InactiveAccount();
    // Replace a grant before committing. A late cache fill cannot overwrite this fence.
    redis
        .opsForValue()
        .set(AccountAccessKey.forUser(userId), Status.WITHDRAWING.name(), Duration.ofSeconds(60));
    db.sql("UPDATE account SET account_status='WITHDRAWING' WHERE user_id=?")
        .param(userId)
        .update();
    db.sql("UPDATE refresh_session SET revoked_at=now() WHERE user_id=? AND revoked_at IS NULL")
        .param(userId)
        .update();
    return true;
  }

  public boolean lockWithdrawing(UUID userId) {
    return db.sql(
            "SELECT user_id FROM account WHERE user_id=? AND account_status='WITHDRAWING' FOR UPDATE")
        .param(userId)
        .query(UUID.class)
        .optional()
        .isPresent();
  }

  @Transactional
  public void restoreAfterRejection(UUID userId) {
    if (db.sql(
                "UPDATE account SET account_status='ACTIVE' WHERE user_id=? AND account_status='WITHDRAWING'")
            .param(userId)
            .update()
        != 1) throw new InactiveAccount();
    // 행 잠금이 풀리기 전에 차단 캐시를 무효화한다. 이미 폐기된 세션은 복구하지 않는다.
    redis.delete(AccountAccessKey.forUser(userId));
  }

  public static final class InactiveAccount extends RuntimeException {}
}
