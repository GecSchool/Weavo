package com.weavo.auth.account.infrastructure;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AccountRepository {
  private final JdbcClient db;

  public AccountRepository(JdbcClient db) {
    this.db = db;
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
