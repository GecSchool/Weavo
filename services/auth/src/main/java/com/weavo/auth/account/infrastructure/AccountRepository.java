package com.weavo.auth.account.infrastructure;

import com.weavo.auth.account.domain.AccountProfile;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AccountRepository {
  private final JdbcClient db;

  public AccountRepository(JdbcClient db) {
    this.db = db;
  }

  public record LoginAccount(UUID userId, String passwordHash, String status) {
    @Override
    public String toString() {
      return "LoginAccount[redacted]";
    }
  }

  public Optional<LoginAccount> lockByEmail(String email) {
    return db.sql(
            "SELECT user_id, password_hash, account_status FROM account WHERE email=? FOR UPDATE")
        .param(email)
        .query((row, index) ->
            new LoginAccount(row.getObject(1, UUID.class), row.getString(2), row.getString(3)))
        .optional();
  }

  public boolean lockActive(UUID userId) {
    return db.sql(
            "SELECT user_id FROM account WHERE user_id=? AND account_status='ACTIVE' FOR UPDATE")
        .param(userId)
        .query(UUID.class)
        .optional()
        .isPresent();
  }

  public Optional<UUID> activeIdByEmail(String email) {
    return db.sql("SELECT user_id FROM account WHERE email=? AND account_status='ACTIVE'")
        .param(email)
        .query(UUID.class)
        .optional();
  }

  public boolean changePassword(UUID userId, String email, String passwordHash) {
    return db.sql(
                "UPDATE account SET password_hash=? WHERE user_id=? AND email=? AND account_status='ACTIVE'")
            .params(passwordHash, userId, email)
            .update()
        == 1;
  }

  public Optional<AccountProfile> findActiveProfile(UUID userId) {
    return db.sql(
            """
            SELECT user_id, email, display_name AS name FROM account
            WHERE user_id = ? AND account_status = 'ACTIVE'
            """)
        .param(userId)
        .query(AccountProfile.class)
        .optional();
  }

  public Optional<AccountProfile> renameActive(UUID userId, String name) {
    return db.sql(
            """
            UPDATE account SET display_name = ?
            WHERE user_id = ? AND account_status = 'ACTIVE'
            RETURNING user_id, email, display_name AS name
            """)
        .params(name, userId)
        .query(AccountProfile.class)
        .optional();
  }

  public boolean insertActive(UUID id, String email, String passwordHash, String displayName) {
    return db.sql(
                """
                INSERT INTO account (user_id, email, password_hash, display_name, account_status)
                VALUES (?, ?, ?, ?, 'ACTIVE')
                ON CONFLICT (email) DO NOTHING
                """)
            .params(id, email, passwordHash, displayName)
            .update()
        == 1;
  }
}
