package com.weavo.auth.withdrawal.infrastructure;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class CleanupRepository {
  private final JdbcClient db;

  public CleanupRepository(JdbcClient db) {
    this.db = db;
  }

  public record Receipt(String status, UUID jobId) {}

  public void start(UUID owner) {
    db.sql("INSERT INTO account_cleanup(owner_id,status,attempts) VALUES (?, 'PENDING', 1)")
        .param(owner)
        .update();
  }

  public Optional<Receipt> lock(UUID owner) {
    return db.sql("SELECT status, cleanup_job_id FROM account_cleanup WHERE owner_id=? FOR UPDATE")
        .param(owner)
        .query((row, index) -> new Receipt(row.getString(1), row.getObject(2, UUID.class)))
        .optional();
  }

  public void retry(UUID owner) {
    db.sql("UPDATE account_cleanup SET attempts=attempts+1, updated_at=now() WHERE owner_id=?")
        .param(owner)
        .update();
  }

  public List<UUID> due() {
    return db.sql(
            """
            SELECT owner_id FROM account_cleanup
            WHERE status='PENDING' AND updated_at <= now() - INTERVAL '30 seconds'
            ORDER BY updated_at LIMIT 10
            """)
        .query(UUID.class)
        .list();
  }

  public boolean claimDue(UUID owner) {
    return db.sql(
                """
                UPDATE account_cleanup SET attempts=attempts+1, updated_at=now()
                WHERE owner_id=? AND status='PENDING' AND updated_at <= now() - INTERVAL '30 seconds'
                """)
            .param(owner)
            .update()
        == 1;
  }

  public boolean cancelFirstAttempt(UUID owner) {
    return db.sql(
                "DELETE FROM account_cleanup WHERE owner_id=? AND status='PENDING' AND attempts=1")
            .param(owner)
            .update()
        == 1;
  }

  public void accept(UUID owner, UUID job) {
    db.sql(
            """
            UPDATE account_cleanup SET status='ACCEPTED', cleanup_job_id=?, updated_at=now()
            WHERE owner_id=? AND status='PENDING'
            """)
        .params(job, owner)
        .update();
  }

  public void failed(UUID owner, String code) {
    db.sql(
            "UPDATE account_cleanup SET status='FAILED', failure_code=?, updated_at=now() WHERE owner_id=?")
        .params(code, owner)
        .update();
  }

  public void erase(UUID owner) {
    db.sql("DELETE FROM refresh_session WHERE user_id=?").param(owner).update();
    if (db.sql("DELETE FROM account WHERE user_id=? AND account_status='WITHDRAWING'")
            .param(owner)
            .update()
        != 1) {
      throw new DataRetrievalFailureException("Missing withdrawing account");
    }
    db.sql(
            """
            UPDATE account_cleanup SET status='SUCCEEDED', failure_code=NULL, updated_at=now()
            WHERE owner_id=?
            """)
        .param(owner)
        .update();
  }
}
