package com.weavo.auth.session.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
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

  public Optional<UUID> activeOwner(String tokenHash) {
    return db.sql(
            """
            SELECT s.user_id FROM refresh_session s
            JOIN account a ON a.user_id = s.user_id
            WHERE s.token_hash = ? AND s.revoked_at IS NULL
              AND s.expires_at > statement_timestamp() AND a.account_status = 'ACTIVE'
            """)
        .param(tokenHash)
        .query(UUID.class)
        .optional();
  }

  public record LogoutSession(UUID userId, boolean revoked) {}

  public Optional<LogoutSession> lockForLogout(String tokenHash) {
    // 정상 요청 재전달을 판별하기 위해 이미 폐기한 세션도 조회한다.
    return db.sql(
            """
            SELECT s.user_id, s.revoked_at IS NOT NULL AS revoked
            FROM refresh_session s JOIN account a ON a.user_id = s.user_id
            WHERE s.token_hash = ? AND a.account_status = 'ACTIVE'
              AND (s.revoked_at IS NOT NULL OR s.expires_at > statement_timestamp())
            FOR UPDATE OF s
            """)
        .param(tokenHash)
        .query((row, index) ->
            new LogoutSession(row.getObject("user_id", UUID.class), row.getBoolean("revoked")))
        .optional();
  }

  public boolean revokeActive(UUID userId, String tokenHash) {
    // 계정 잠금을 기다린 시간도 만료 판정에 반영한다.
    return db.sql(
                """
                UPDATE refresh_session SET revoked_at = statement_timestamp()
                WHERE user_id = ? AND token_hash = ? AND revoked_at IS NULL
                  AND expires_at > statement_timestamp()
                """)
            .params(userId, tokenHash)
            .update()
        == 1;
  }

  public void revokeAll(UUID userId) {
    db.sql(
            "UPDATE refresh_session SET revoked_at = statement_timestamp() WHERE user_id=? AND revoked_at IS NULL")
        .param(userId)
        .update();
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
