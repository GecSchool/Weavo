package com.weavo.control.project.application;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class ProjectCreationService {
  public record Settings(
      String name, String purpose, List<String> sourceUrls, boolean emailEnabled) {}

  private final JdbcClient db;
  private final ObjectMapper json;

  public ProjectCreationService(JdbcClient db, ObjectMapper json) {
    this.db = db;
    this.json = json;
  }

  @Transactional
  public Optional<UUID> create(UUID owner, UUID key, Settings settings) {
    db.sql("SELECT pg_advisory_xact_lock(hashtextextended(?,0))")
        .param("account-deletion:" + owner)
        .query((r, n) -> true)
        .single();
    if (db.sql("SELECT EXISTS(SELECT 1 FROM account_deletion WHERE owner_id=?)")
        .param(owner)
        .query(Boolean.class)
        .single()) return Optional.empty();
    var project = UUID.randomUUID();
    var hash = fingerprint(settings);
    int inserted =
        db.sql(
                """
                INSERT INTO project_creation(owner_id, idempotency_key, request_hash, project_id, expires_at)
                VALUES (?, ?, ?, ?, now() + interval '24 hours')
                ON CONFLICT (owner_id, idempotency_key) DO NOTHING
                """)
            .params(owner, key.toString(), hash, project)
            .update();
    if (inserted == 0) {
      return db.sql(
              """
              SELECT project_id FROM project_creation
              WHERE owner_id=? AND idempotency_key=? AND request_hash=?
              """)
          .params(owner, key.toString(), hash)
          .query(UUID.class)
          .optional();
    }
    db.sql(
            """
            INSERT INTO project(project_id, owner_id, name, collection_purpose, email_enabled, status)
            VALUES (?, ?, ?, ?, ?, 'DRAFT')
            """)
        .params(project, owner, settings.name(), settings.purpose(), settings.emailEnabled())
        .update();
    for (String url : settings.sourceUrls()) {
      db.sql(
              """
              INSERT INTO project_source(project_source_id, project_id, submitted_list_url, status)
              VALUES (?, ?, ?, 'PENDING')
              """)
          .params(UUID.randomUUID(), project, url)
          .update();
    }
    return Optional.of(project);
  }

  private String fingerprint(Settings settings) {
    try {
      return HexFormat.of()
          .formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(settings)));
    } catch (NoSuchAlgorithmException unavailable) {
      throw new IllegalStateException(unavailable);
    }
  }
}
