package com.weavo.ingestion.collection;

import static com.weavo.ingestion.dataset.ChangeFixture.payload;

import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** 적재 fixture의 프로젝트에 보낼 dataset.apply 명령. */
final class DatasetCommands {
  private DatasetCommands() {}

  /** v1에서 v2로 가는 리비전을 시작하고 v2 정의를 준비한다. */
  static void openRevision(IngestFixture fixture, UUID change) {
    var begin = IngestProbe.revision(fixture);
    begin.put("parent_job_id", change.toString());
    payload(begin).put("change_job_id", change.toString());
    fixture.handle(begin);
    var prepare = fixture.changes.command("schema.prepare", change);
    payload(prepare).put("schema_version", 2);
    fixture.handle(prepare);
  }

  static ObjectNode prepareRows(IngestFixture fixture, UUID change, String... titles) {
    var execute = fixture.execute("PREPARE", change, titles);
    payload(execute).put("schema_version", 2);
    return execute;
  }

  static ObjectNode replace(IngestFixture fixture, UUID change, JsonNode preparedJob) {
    var message = fixture.changes.command("dataset.apply", change);
    var payload = payload(message);
    ids(payload, "final_project_source_ids", List.of(fixture.source));
    ((ObjectNode) payload.get("prepared_results").get(0))
        .put("project_source_id", fixture.source.toString())
        .set("prepared_job_id", preparedJob);
    ((ObjectNode) payload.get("connector_revisions").get(0))
        .put("project_source_id", fixture.source.toString())
        .put("connector_revision", 2);
    return message;
  }

  /** 삭제만 있는 변경. published가 false면 최초 공개 전이다. */
  static ObjectNode beginDeletion(IngestFixture fixture, boolean published, UUID source) {
    var message = fixture.changes.command("dataset-begin-change");
    var payload = versions(message, published);
    ids(payload, "target_project_source_ids", List.of(source));
    ids(payload, "add_project_source_ids", List.of());
    ids(payload, "delete_project_source_ids", List.of(source));
    payload.putArray("target_connector_revisions");
    return message;
  }

  static ObjectNode updateSources(
      IngestFixture fixture, boolean published, List<UUID> remaining, UUID deleted) {
    var message = fixture.changes.command("dataset-update-sources");
    var payload = versions(message, published);
    ids(payload, "final_project_source_ids", remaining);
    ids(payload, "delete_project_source_ids", List.of(deleted));
    return message;
  }

  /** change가 null이면 공개 중인 출처가 대상이다. */
  static ObjectNode connector(IngestFixture fixture, UUID change, int version) {
    var message =
        fixture.changes.command(
            change == null ? "dataset-set-connector-active" : "dataset-set-connector-change");
    payload(message)
        .put("project_source_id", fixture.source.toString())
        .put("change_job_id", change == null ? null : change.toString())
        .put("schema_version", version);
    return message;
  }

  static ObjectNode metadata(IngestFixture fixture) {
    var message = fixture.changes.command("dataset-update-metadata");
    payload(message).putNull("change_job_id").put("expected_metadata_revision", 1);
    return message;
  }

  static ObjectNode deleteProject(IngestFixture fixture) {
    var message = fixture.changes.command("project-data.delete");
    payload(message).remove("change_job_id");
    return message;
  }

  private static ObjectNode versions(ObjectNode message, boolean published) {
    return payload(message)
        .put("expected_schema_version", published ? 1 : null)
        .put("target_schema_version", 1);
  }

  private static void ids(ObjectNode payload, String name, List<UUID> ids) {
    ArrayNode array = payload.putArray(name);
    ids.forEach(id -> array.add(id.toString()));
  }
}
