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
  public void beginWithdrawal(UUID userId) {
    var state =
        db.sql("SELECT account_status FROM account WHERE user_id=? FOR UPDATE")
            .param(userId)
            .query(String.class)
            .single();
    if ("WITHDRAWING".equals(state)) return;
    if (!"ACTIVE".equals(state)) throw new IllegalStateException("Inactive account");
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
  }
}
