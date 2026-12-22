package com.weavo.ingestion.job;

import static com.weavo.worker.infrastructure.messaging.MessageValidation.member;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.object;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.timestamp;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.uuid;

import com.weavo.worker.infrastructure.messaging.MessageValidation;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.UUID;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** 공통 envelope를 검증한 작업. 같은 작업의 본문이 바뀌었는지 requestHash로 구분한다. */
public record Command(
    UUID jobId,
    UUID parentJobId,
    String type,
    UUID projectId,
    OffsetDateTime expiresAt,
    JsonNode payload,
    String requestHash) {
  private static final JsonMapper JSON =
      JsonMapper.builder()
          .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
          .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
          .build();

  public static Command read(String body) {
    var root = object(JSON.readTree(body), "$", false);
    String type = MessageValidation.commandType(root);
    var job = member(root, "job_id", "$", false);
    uuid(job, "$.job_id", false);
    var parent = member(root, "parent_job_id", "$", true);
    uuid(parent, "$.parent_job_id", true);
    var expires = member(root, "expires_at", "$", false);
    timestamp(expires, "$.expires_at", false);
    var payload = object(member(root, "payload", "$", false), "$.payload", false);
    var project = member(payload, "project_id", "$.payload", false);
    uuid(project, "$.payload.project_id", false);
    return new Command(
        UUID.fromString(job.stringValue()),
        parent.isNull() ? null : UUID.fromString(parent.stringValue()),
        type,
        UUID.fromString(project.stringValue()),
        OffsetDateTime.parse(expires.stringValue()),
        payload,
        hash(root));
  }

  // 키 순서와 공백만 다른 재전달은 같은 요청으로 본다.
  private static String hash(JsonNode root) {
    try {
      var canonical = JSON.writeValueAsString(JSON.treeToValue(root, Object.class));
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException unavailable) {
      throw new IllegalStateException("SHA-256 unavailable", unavailable);
    }
  }
}
