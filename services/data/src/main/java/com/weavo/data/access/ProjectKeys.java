package com.weavo.data.access;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class ProjectKeys {
  private final JdbcClient db;

  public ProjectKeys(JdbcClient db) {
    this.db = db;
  }

  public Optional<UUID> findActiveKey(UUID projectId, String secret) {
    if (secret == null || secret.isBlank() || secret.contains(",")) return Optional.empty();
    return db.sql(
            """
            SELECT key_id FROM api_key
            WHERE project_id = ? AND secret_hash = ? AND revoked_at IS NULL
            """)
        .param(projectId)
        .param(hash(secret))
        .query(UUID.class)
        .optional();
  }

  public List<ActiveKey> findActiveKeys(UUID projectId) {
    return db.sql(
            """
            SELECT key_id, name FROM api_key
            WHERE project_id = ? AND revoked_at IS NULL ORDER BY name, key_id
            """)
        .param(projectId)
        .query(
            (row, n) -> new ActiveKey(row.getObject("key_id", UUID.class), row.getString("name")))
        .list();
  }

  /** 상태 행이 없는 새 프로젝트는 만들고, 트랜잭션이 끝날 때까지 잠근다. */
  @Transactional(propagation = Propagation.MANDATORY)
  public String lockProjectState(UUID projectId) {
    db.sql(
            """
            INSERT INTO project_data_state(project_id, write_state) VALUES (?, 'ACTIVE')
            ON CONFLICT DO NOTHING
            """)
        .param(projectId)
        .update();
    return db.sql("SELECT write_state FROM project_data_state WHERE project_id = ? FOR UPDATE")
        .param(projectId)
        .query(String.class)
        .single();
  }

  public void insert(UUID projectId, UUID keyId, String name, String secret) {
    db.sql("INSERT INTO api_key(key_id, project_id, name, secret_hash) VALUES (?, ?, ?, ?)")
        .params(keyId, projectId, name, hash(secret))
        .update();
  }

  /** 이번 호출로 폐기됐을 때만 true다. */
  public boolean revoke(UUID projectId, UUID keyId) {
    return db.sql(
                """
                UPDATE api_key SET revoked_at = now()
                WHERE project_id = ? AND key_id = ? AND revoked_at IS NULL
                """)
            .params(projectId, keyId)
            .update()
        == 1;
  }

  public boolean exists(UUID projectId, UUID keyId) {
    return db.sql("SELECT EXISTS (SELECT 1 FROM api_key WHERE project_id = ? AND key_id = ?)")
        .params(projectId, keyId)
        .query(Boolean.class)
        .single();
  }

  public record ActiveKey(UUID id, String name) {}

  static String hash(String secret) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException unavailable) {
      throw new IllegalStateException("SHA-256 unavailable", unavailable);
    }
  }
}
