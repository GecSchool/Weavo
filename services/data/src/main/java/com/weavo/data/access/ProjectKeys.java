package com.weavo.data.access;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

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
