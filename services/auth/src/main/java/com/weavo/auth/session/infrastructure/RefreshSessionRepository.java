package com.weavo.auth.session.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class RefreshSessionRepository {
  private final JdbcClient db;

  public RefreshSessionRepository(JdbcClient db) {
    this.db = db;
  }

  public void insert(UUID userId, String tokenHash, Instant expiresAt) {
    int inserted =
        db.sql(
                """
                INSERT INTO refresh_session (session_id, user_id, token_hash, expires_at)
                VALUES (?, ?, ?, ?)
                """)
            .params(UUID.randomUUID(), userId, tokenHash, Timestamp.from(expiresAt))
            .update();
    if (inserted != 1) {
      throw new DataIntegrityViolationException("Refresh session was not created");
    }
  }
}
