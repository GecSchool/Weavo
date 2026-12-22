package com.weavo.ingestion.collection;

import com.weavo.ingestion.collection.IngestFixture.Services;
import com.weavo.testing.FlowSuite;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

public final class DatasetProbe {
  private final Services services;

  public DatasetProbe(Services services) {
    this.services = services;
  }

  public Map<String, FlowSuite.Probe> probes() {
    return Map.ofEntries(
        Map.entry("ingestion-connector-active", this::activeConnector),
        Map.entry("ingestion-connector-pending", this::pendingConnector),
        Map.entry("ingestion-delete-last", this::deleteLast),
        Map.entry("ingestion-delete-before-public", this::deleteBeforePublic),
        Map.entry("ingestion-source-update", this::deleteOne),
        Map.entry("ingestion-replace", this::replace),
        Map.entry("ingestion-mixed-prepare", this::otherChange),
        Map.entry("ingestion-replay", this::replay),
        Map.entry("ingestion-metadata", this::metadata),
        Map.entry("ingestion-delete", this::deleteProject));
  }

  private Object activeConnector(JsonNode input) {
    try (var fixture = new IngestFixture(services)) {
      fixture.published();
      DatasetCommands.openRevision(fixture, fixture.changes.change);
      return connector(fixture, DatasetCommands.connector(fixture, null, 1));
    }
  }

  private Object pendingConnector(JsonNode input) {
    try (var fixture = new IngestFixture(services)) {
      fixture.published();
      if (input.path("open").booleanValue()) {
        DatasetCommands.openRevision(fixture, fixture.changes.change);
      }
      return connector(fixture, DatasetCommands.connector(fixture, fixture.changes.change, 2));
    }
  }

  private Object connector(IngestFixture fixture, ObjectNode message) {
    var active = active(fixture);
    var pending = pending(fixture);
    fixture.handle(message);
    return Map.of(
        "outbox",
        outbox(fixture, message),
        "activeChanged",
        !active.equals(active(fixture)),
        "pendingChanged",
        !pending.equals(pending(fixture)));
  }

  private Object deleteLast(JsonNode input) {
    try (var fixture = new IngestFixture(services)) {
      fixture.published();
      fixture.handle(fixture.recurring("공지"));
      fixture.handle(DatasetCommands.beginDeletion(fixture, true, fixture.source));
      var update = DatasetCommands.updateSources(fixture, true, List.of(), fixture.source);
      var result = fixture.handle(update);
      return Map.of(
          "sources",
          result.get("active_project_source_ids").size() + (int) fixture.changes.records(),
          "schemaRetained",
          Integer.valueOf(1).equals(fixture.activeVersion())
              && count(fixture, "schema_field", "true") == 1,
          "outbox",
          outbox(fixture, update));
    }
  }

  private Object deleteBeforePublic(JsonNode input) {
    try (var fixture = new IngestFixture(services)) {
      fixture.prepared();
      fixture.handle(fixture.changes.command("dataset-end-change"));
      // 종료한 변경은 다시 열 수 없으므로 삭제는 새 변경으로 시작한다.
      var change = UUID.randomUUID();
      var begin = rename(DatasetCommands.beginDeletion(fixture, false, fixture.source), change);
      fixture.handle(begin);
      var update =
          rename(DatasetCommands.updateSources(fixture, false, List.of(), fixture.source), change);
      var result = fixture.handle(update);
      return Map.of(
          "public",
          fixture.activeVersion() != null
              || !result.get("dataset_revision").isNull()
              || !"SUCCEEDED".equals(result.get("status").stringValue()),
          "outbox",
          outbox(fixture, update));
    }
  }

  private Object deleteOne(JsonNode input) {
    try (var fixture = new IngestFixture(services);
        var other = new IngestFixture(services)) {
      fixture.published();
      other.published();
      var removed = UUID.randomUUID();
      fixture.activate(removed, 1);
      fixture.changes.record(fixture.source);
      fixture.changes.record(removed);
      other.changes.record(removed);
      fixture.handle(DatasetCommands.beginDeletion(fixture, true, removed));
      var update = DatasetCommands.updateSources(fixture, true, List.of(fixture.source), removed);
      fixture.handle(update);
      long remaining =
          count(fixture, "record", "project_source_id='" + fixture.source + "'")
              + other.changes.records();
      long selected = count(fixture, "record", "project_source_id='" + removed + "'");
      return Map.of(
          "unrelatedRemoved", 2 - remaining + selected, "outbox", outbox(fixture, update));
    }
  }

  private Object replace(JsonNode input) {
    try (var fixture = new IngestFixture(services)) {
      var replace = ready(fixture);
      long before = revision(fixture);
      fixture.handle(replace);
      return Map.of(
          "outbox",
          outbox(fixture, replace),
          "active",
          fixture.activeVersion(),
          "switches",
          revision(fixture) - before);
    }
  }

  private Object replay(JsonNode input) {
    try (var fixture = new IngestFixture(services)) {
      var replace = ready(fixture);
      long before = revision(fixture);
      fixture.handle(replace);
      var original = fixture.changes.results(replace);
      for (int i = 1; i < input.path("deliveries").intValue(); i++) fixture.handle(replace);
      return Map.of(
          "switches",
          revision(fixture) - before,
          "sameResultEvent",
          original.equals(fixture.changes.results(replace)));
    }
  }

  private Object otherChange(JsonNode input) {
    try (var fixture = new IngestFixture(services)) {
      fixture.published();
      DatasetCommands.openRevision(fixture, fixture.changes.change);
      var old = DatasetCommands.prepareRows(fixture, fixture.changes.change, "이전 변경");
      fixture.handle(old);
      fixture.handle(fixture.changes.command("dataset-end-change"));
      var next = UUID.randomUUID();
      DatasetCommands.openRevision(fixture, next);
      long before = revision(fixture);
      fixture.handle(DatasetCommands.replace(fixture, next, old.get("job_id")));
      return Map.of("switches", revision(fixture) - before);
    }
  }

  private Object metadata(JsonNode input) {
    try (var fixture = new IngestFixture(services)) {
      fixture.published();
      var update = DatasetCommands.metadata(fixture);
      var result = fixture.handle(update);
      boolean renamed = count(fixture, "schema_field", "display_name='공지 제목'") == 1;
      return Map.of(
          "outbox",
          outbox(fixture, update),
          "schemaVersionChanged",
          !renamed
              || !Integer.valueOf(1).equals(fixture.activeVersion())
              || result.get("metadata_revision").intValue() != 2);
    }
  }

  private Object deleteProject(JsonNode input) {
    try (var fixture = new IngestFixture(services)) {
      fixture.published();
      fixture.handle(fixture.recurring(titles(input.path("public").intValue())));
      DatasetCommands.openRevision(fixture, fixture.changes.change);
      fixture.handle(
          DatasetCommands.prepareRows(
              fixture, fixture.changes.change, titles(input.path("prepared").intValue())));
      if (fixture.changes.records() != 5) throw new IllegalStateException("Not seeded");
      var delete = DatasetCommands.deleteProject(fixture);
      fixture.handle(delete);
      return Map.of(
          "public",
          count(fixture, "record", "prepare_job_id IS NULL"),
          "prepared",
          count(fixture, "record", "prepare_job_id IS NOT NULL"),
          "outbox",
          outbox(fixture, delete));
    }
  }

  private ObjectNode ready(IngestFixture fixture) {
    fixture.published();
    fixture.handle(fixture.recurring("이전 공지"));
    DatasetCommands.openRevision(fixture, fixture.changes.change);
    var rows = DatasetCommands.prepareRows(fixture, fixture.changes.change, "새 공지");
    fixture.handle(rows);
    return DatasetCommands.replace(fixture, fixture.changes.change, rows.get("job_id"));
  }

  private static ObjectNode rename(ObjectNode message, UUID change) {
    message.put("parent_job_id", change.toString());
    ((ObjectNode) message.get("payload")).put("change_job_id", change.toString());
    return message;
  }

  private static String[] titles(int count) {
    var titles = new String[count];
    for (int i = 0; i < count; i++) titles[i] = "공지 " + i;
    return titles;
  }

  private static List<String> outbox(IngestFixture fixture, ObjectNode message) {
    return fixture.changes.results(message).stream()
        .map(event -> event.get("event_type").stringValue())
        .toList();
  }

  private long count(IngestFixture fixture, String table, String condition) {
    return services
        .db()
        .sql("SELECT count(*) FROM " + table + " WHERE project_id=? AND " + condition)
        .param(fixture.changes.project)
        .query(Long.class)
        .single();
  }

  private long revision(IngestFixture fixture) {
    return services.receipts().find(fixture.changes.project).revision();
  }

  private List<Integer> active(IngestFixture fixture) {
    return services
        .db()
        .sql("SELECT active_connector_revision FROM source_write_guard WHERE project_id=?")
        .param(fixture.changes.project)
        .query(Integer.class)
        .list();
  }

  private List<String> pending(IngestFixture fixture) {
    return services
        .db()
        .sql("SELECT pending_connector_revisions::text FROM change_guard WHERE project_id=?")
        .param(fixture.changes.project)
        .query(String.class)
        .list();
  }
}
