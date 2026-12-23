package com.weavo.control.collection.domain;

import static com.weavo.worker.infrastructure.messaging.MessageValidation.*;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** 수집 결과의 형식과 시도별 스냅샷 범위를 확인한다. 참여 대상과 버전은 원본 명령과 대조한다. */
public record CollectionCompletion(
    UUID event,
    UUID job,
    UUID attempt,
    UUID source,
    int navigation,
    String status,
    String reason,
    Instant started,
    Instant finished,
    Long listCount,
    JsonNode snapshot,
    Map<UUID, JsonNode> results) {
  private static final String PAYLOAD = "$.payload";
  private static final Set<String> STATUSES = Set.of("SUCCEEDED", "PARTIAL", "FAILED", "CANCELLED");
  private static final Set<String> REASONS =
      Set.of(
          "TIME_LIMIT",
          "END_OF_LIST",
          "NO_CHANGE",
          "NAVIGATION_FAILED",
          "ACCESS_BLOCKED",
          "TECHNICAL_FAILURE",
          "EMPTY_LIST",
          "CANCELLED");

  public static CollectionCompletion parse(JsonNode envelope, String bucket) {
    if (!"collection.completed".equals(eventType(envelope))) invalid("$.event_type");
    var event = UUID.fromString(envelope.get("event_id").stringValue());
    var job = UUID.fromString(envelope.get("job_id").stringValue());
    var payload = envelope.get("payload");
    var attempt = id(payload, "attempt_id", PAYLOAD);
    var source = id(payload, "source_id", PAYLOAD);
    var navigation = payload.get("navigation_revision");
    positiveInt(navigation, PAYLOAD + ".navigation_revision");
    var status = choice(payload.get("status"), PAYLOAD + ".status", STATUSES);
    var reason = choice(payload.get("stop_reason"), PAYLOAD + ".stop_reason", REASONS);
    var started = time(payload, "started_at");
    var finished = time(payload, "finished_at");
    if (finished.isBefore(started)) invalid(PAYLOAD + ".finished_at");
    var count = count(payload, "list_item_count", PAYLOAD);
    error(payload, PAYLOAD);

    var snapshot = member(payload, "snapshot_ref", PAYLOAD, true);
    objectReference(snapshot, PAYLOAD + ".snapshot_ref", true);
    if (!snapshot.isNull()) {
      String key = "collections/" + job + "/attempts/" + attempt + "/manifest.json";
      if (!snapshot.get("bucket").stringValue().equals(bucket)
          || !key.equals(snapshot.get("key").stringValue())) invalid(PAYLOAD + ".snapshot_ref");
    }

    boolean eligible =
        !snapshot.isNull()
            && (count == null || count > 0)
            && !"EMPTY_LIST".equals(reason)
            && !"CANCELLED".equals(reason)
            && allowsIngestion(status);
    var rows = array(payload.get("project_results"), PAYLOAD + ".project_results");
    if (rows.isEmpty()) invalid(PAYLOAD + ".project_results");
    var results = new HashMap<UUID, JsonNode>();
    for (int i = 0; i < rows.size(); i++) {
      String path = PAYLOAD + ".project_results[" + i + "]";
      var row = object(rows.get(i), path, false);
      id(row, "project_id", path);
      var target = id(row, "project_source_id", path);
      if (results.putIfAbsent(target, row) != null) invalid(path + ".project_source_id");
      positiveInt(row.get("schema_version"), path + ".schema_version");
      positiveInt(row.get("connector_revision"), path + ".connector_revision");
      var state = choice(row.get("status"), path + ".status", STATUSES);
      var normal = count(row, "normal_extracted_record_count", path);
      if (row.has("null_skipped_record_count")) {
        positive(row.get("null_skipped_record_count"), path + ".null_skipped_record_count", false);
      }
      error(row, path);
      var ingest = row.get("can_ingest");
      bool(ingest, path + ".can_ingest");
      if (ingest.booleanValue()
          && (!eligible || !allowsIngestion(state) || normal == null || normal == 0)) {
        invalid(path + ".can_ingest");
      }
    }
    return new CollectionCompletion(
        event,
        job,
        attempt,
        source,
        navigation.intValue(),
        status,
        reason,
        started,
        finished,
        count,
        snapshot,
        Map.copyOf(results));
  }

  private static boolean allowsIngestion(String status) {
    return "SUCCEEDED".equals(status) || "PARTIAL".equals(status);
  }

  private static void error(JsonNode node, String path) {
    messageError(member(node, "error", path, true), path + ".error", true);
  }

  private static UUID id(JsonNode node, String name, String path) {
    var value = node.get(name);
    uuid(value, path + "." + name, false);
    return UUID.fromString(value.stringValue());
  }

  private static Long count(JsonNode node, String name, String path) {
    var value = member(node, name, path, true);
    nonnegative(value, path + "." + name, true);
    return value.isNull() ? null : value.longValue();
  }

  private static Instant time(JsonNode payload, String name) {
    var value = payload.get(name);
    timestamp(value, PAYLOAD + "." + name, false);
    return Instant.parse(value.stringValue().replaceFirst("(\\.\\d{9})\\d+", "$1"));
  }
}
