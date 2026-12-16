package com.weavo.testing;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 문서의 예시를 독립된 메시지로 복사한다. 재전달 시에는 최초 생성한 객체를 그대로 사용한다. */
public final class Messages {
  private Messages() {}

  private static final JsonMapper JSON = JsonMapper.shared();
  private static final String ANALYSIS = "4ad6b0fb-6031-4c38-a8a9-7f52185a6601";
  private static final String COLLECTION = "6a2f36b6-0524-4bdb-b66a-c6cf27aafdfc";
  private static final String SCHEDULE = "collection.schedule.triggered";
  public static final Set<String> COMMANDS =
      Set.of(
          "analysis.execute",
          "collection.execute",
          "ingestion.execute",
          "schema.prepare",
          "dataset.apply",
          "project-data.delete");
  public static final Set<String> RESULTS =
      Set.of(
          "analysis.completed",
          "collection.completed",
          "ingestion.completed",
          "schema.prepared",
          "dataset.applied",
          "project-data.deleted",
          "job.issue.detected");
  public static final Map<String, String> VARIANTS =
      Map.ofEntries(
          Map.entry("analysis-failed", "analysis.completed"),
          Map.entry("collection-completed-null-skips", "collection.completed"),
          Map.entry("collection-empty-list", "job.issue.detected"),
          Map.entry("collection-empty-extraction-null-skips", "job.issue.detected"),
          Map.entry("ingestion-failed", "ingestion.completed"),
          Map.entry("project-data-delete-failed", "project-data.deleted"),
          Map.entry("dataset-begin-change", "dataset.apply"),
          Map.entry("dataset-end-change", "dataset.apply"),
          Map.entry("dataset-end-result", "dataset.applied"),
          Map.entry("dataset-set-connector-active", "dataset.apply"),
          Map.entry("dataset-set-connector-active-result", "dataset.applied"),
          Map.entry("dataset-set-connector-change", "dataset.apply"),
          Map.entry("dataset-update-metadata", "dataset.apply"),
          Map.entry("dataset-update-metadata-result", "dataset.applied"),
          Map.entry("dataset-update-sources", "dataset.apply"),
          Map.entry("dataset-update-sources-result", "dataset.applied"));

  public static ObjectNode example(String name) {
    return example(name, Instant.parse("2026-11-06T00:00:00Z"));
  }

  public static ObjectNode example(String name, Instant start) {
    var type = VARIANTS.getOrDefault(name, name);
    if (!type.equals(SCHEDULE) && !COMMANDS.contains(type) && !RESULTS.contains(type))
      throw new IllegalArgumentException(name);
    ObjectNode payload;
    try (var stream = Messages.class.getResourceAsStream("/weavo/messages/" + name + ".json")) {
      if (stream == null) throw new IllegalArgumentException(name);
      payload = (ObjectNode) JSON.readTree(stream);
    } catch (IOException ex) {
      throw new UncheckedIOException(ex);
    }
    if (type.equals(SCHEDULE)) return payload;
    var env = JSON.createObjectNode().put("format_version", 1);
    String job =
        switch (type) {
          case "analysis.execute", "analysis.completed" -> ANALYSIS;
          case "collection.execute", "collection.completed", "job.issue.detected" -> COLLECTION;
          default -> UUID.randomUUID().toString();
        };
    env.put("job_id", job);
    if (COMMANDS.contains(type)) {
      env.put("command_type", type)
          .put("requested_at", start.toString())
          .put("expires_at", start.plusSeconds(600).toString());
      if (type.equals("ingestion.execute")) env.put("parent_job_id", COLLECTION);
      else if (payload.hasNonNull("change_job_id"))
        env.set("parent_job_id", payload.get("change_job_id"));
      else env.putNull("parent_job_id");
    } else {
      env.put("event_type", type)
          .put("event_id", UUID.randomUUID().toString())
          .put("occurred_at", start.plusSeconds(71).toString());
    }
    env.set("payload", payload);
    return env;
  }

  /** 결과 예제를 요청과 연결한다. 새 시도의 S3 경로와 payload를 바꾸는 경우 호출자가 함께 설정한다. */
  public static ObjectNode resultFor(ObjectNode command, String resultName) {
    var result = example(resultName);
    String type = command.path("command_type").asString("");
    String event = result.path("event_type").stringValue();
    boolean allowed =
        switch (type) {
          case "analysis.execute" -> "analysis.completed".equals(event);
          case "collection.execute" ->
              "collection.completed".equals(event) || "job.issue.detected".equals(event);
          case "schema.prepare" -> "schema.prepared".equals(event);
          case "ingestion.execute" -> "ingestion.completed".equals(event);
          case "dataset.apply" -> "dataset.applied".equals(event);
          case "project-data.delete" -> "project-data.deleted".equals(event);
          default -> false;
        };
    if (!allowed || !command.hasNonNull("job_id"))
      throw new IllegalArgumentException("Incompatible command and result");
    result.set("job_id", command.get("job_id"));
    result.put(
        "occurred_at",
        Instant.parse(command.path("requested_at").stringValue()).plusSeconds(71).toString());
    return result;
  }
}
