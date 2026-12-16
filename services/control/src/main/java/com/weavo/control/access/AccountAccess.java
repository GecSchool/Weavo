package com.weavo.control.access;

import com.weavo.http.AccountAccessKey;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;

public final class AccountAccess {
  public enum Status {
    ACTIVE,
    BLOCKED,
    UNAVAILABLE
  }

  private final AccountAccessClient auth;
  private final StringRedisTemplate redis;

  AccountAccess(AccountAccessClient auth, StringRedisTemplate redis) {
    this.auth = auth;
    this.redis = redis;
  }

  public Status lookup(UUID userId) {
    try {
      var value = redis.opsForValue().get(AccountAccessKey.forUser(userId));
      if ("ACTIVE".equals(value)) return Status.ACTIVE;
      if ("WITHDRAWING".equals(value) || "DELETED".equals(value)) return Status.BLOCKED;
    } catch (DataAccessException unavailable) {
      // Only Auth may repopulate Redis while holding the corresponding account lock.
    }
    return auth.lookup(userId);
  }
}
