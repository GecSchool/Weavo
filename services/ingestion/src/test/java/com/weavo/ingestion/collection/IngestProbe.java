package com.weavo.ingestion.collection;

import static com.weavo.ingestion.dataset.ChangeFixture.payload;

import com.weavo.extraction.FieldValueProcessor.ParserUnavailable;
import com.weavo.ingestion.collection.IngestFixture.Services;
import com.weavo.ingestion.collection.infrastructure.RecordWriter;
import com.weavo.ingestion.job.ReceiptService;
import com.weavo.ingestion.job.ResultOutbox;
import com.weavo.testing.FlowSuite;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

public final class IngestProbe {
  private final Services services;

  public IngestProbe(Services services) {
    this.services = services;
  }

  public Map<String, FlowSuite.Probe> probes() {
    return Map.ofEntries(
        Map.entry("ingestion-publish", this::publish),
        Map.entry("ingestion-dedup", this::dedup),
        Map.entry("ingestion-manifest", this::manifest),
        Map.entry("ingestion-db-down", this::databaseDown),
        Map.entry("ingestion-parser-down", this::parserDown),
        Map.entry("ingestion-failure-sidecar", this::sidecar),
        Map.entry("ingestion-empty", this::empty),
        Map.entry("ingestion-receipt", this::redelivery),
        Map.entry("ingestion-late-write", this::deleted),
        Map.entry("ingestion-hash-conflict", this::changedBody),
        Map.entry("ingestion-delayed", this::closed));
  }

  private Object publish(JsonNode input) {
    try (var fixture = new IngestFixture(services)) {
      fixture.prepared();
      var titles = new String[input.path("normal").intValue()];
      for (int i = 0; i < titles.length; i++) titles[i] = "공지 " + i;
      var execute =
          fixture.execute(input.path("mode").stringValue(), fixture.changes.change, titles);
      var result = fixture.handle(execute);
      return Map.of(
          "active",
          fixture.activeVersion(),
          "outbox",
          fixture.changes.results(execute).stream()
              .map(event -> event.get("event_type").stringValue())
              .toList(),
          "normal",
          result.get("normal_extracted_record_count").intValue());
    }
  }

  private Object dedup(JsonNode input) {
    try (var fixture = new IngestFixture(services)) {
      fixture.published();
      int older = input.path("olderMatches").intValue();
      var titles = new String[older + input.path("new").intValue()];
      for (int i = 0; i < titles.length; i++) titles[i] = (i < older ? "예전 " : "새 글 ") + i;
      fixture.handle(
          fixture.recurring(java.util.Arrays.copyOf(titles, older))); // 가장 오래된 값으로 먼저 저장한다.
      fixture.handle(fixture.recurring("최근 1", "최근 2", "최근 3"));
      long before = fixture.changes.records();
      fixture.handle(fixture.recurring(titles));
      return Map.of("inserted", fixture.changes.records() - before);
    }
  }

  private Object manifest(JsonNode input) {
    try (var fixture = new IngestFixture(services)) {
      fixture.published();
      var execute = fixture.recurring("공지");
      if (input.path("wrongAttempt").booleanValue()) {
        var manifest = fixture.manifest(execute).put("attempt_id", UUID.randomUUID().toString());
        fixture.store.objects.put(IngestFixture.manifestKey(execute), manifest.toString());
      }
      return Map.of(
          "success",
          "SUCCEEDED".equals(fixture.handle(execute).get("status").stringValue()),
          "writes",
          fixture.changes.records());
    }
  }

  private Object databaseDown(JsonNode input) {
    var data = new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:1/down", "none", "none");
    var db = JdbcClient.create(data);
    var transactions = new TransactionTemplate(new DataSourceTransactionManager(data));
    var receipts = new ReceiptService(db, transactions, new ResultOutbox(db, transactions, null));
    var down =
        new Services(
            services.db(), services.datasets(), services.schemas(), receipts, new RecordWriter(db));
    try (var fixture = new IngestFixture(down)) {
      fixture.published();
      var execute = fixture.recurring("공지");
      boolean ack = true;
      try {
        fixture.handle(execute);
      } catch (RuntimeException unavailable) {
        ack = false;
      }
      return Map.of("ack", ack, "published", fixture.changes.results(execute).size());
    }
  }

  private Object parserDown(JsonNode input) {
    try (var fixture =
        new IngestFixture(
            services,
            (code, values) -> {
              throw new ParserUnavailable("HTTP_UNAVAILABLE");
            })) {
      fixture.published();
      var execute = fixture.recurring("공지");
      var result = new HashMap<String, Object>();
      result.put("normal", fixture.handle(execute).get("normal_extracted_record_count"));
      result.put("fieldFailureSidecars", fixture.store.sidecars().size());
      result.put("zeroIssues", emptyIssues(fixture, execute));
      return result;
    }
  }

  private Object sidecar(JsonNode input) {
    try (var fixture = new IngestFixture(services)) {
      fixture.published();
      var execute = fixture.recurring("공지");
      ((ObjectNode) IngestFixture.connector(execute).get("parser"))
          .put("code", "throw new IllegalStateException();");
      fixture.handle(execute);
      var sidecars = fixture.store.sidecars();
      boolean crossProject =
          sidecars.stream()
              .map(key ->
                  tools.jackson.databind.json.JsonMapper.shared()
                      .readTree(fixture.store.objects.get(key)))
              .anyMatch(body ->
                  !fixture.changes.project.toString().equals(body.get("project_id").stringValue())
                      || !fixture
                          .source
                          .toString()
                          .equals(body.get("project_source_id").stringValue())
                      || !IngestFixture.TITLE.equals(body.get("field_id").stringValue()));
      return Map.of("fieldFailureSidecars", sidecars.size(), "crossProjectEvidence", crossProject);
    }
  }

  private Object empty(JsonNode input) {
    try (var fixture = new IngestFixture(services)) {
      fixture.published();
      fixture.handle(fixture.recurring("기존 공지"));
      long before = fixture.changes.records();
      var execute = fixture.recurring(new String[input.path("normal").intValue()]);
      var result = fixture.handle(execute);
      return Map.of(
          "normal",
          result.get("normal_extracted_record_count").intValue(),
          "removed",
          before - fixture.changes.records(),
          "zeroIssues",
          emptyIssues(fixture, execute));
    }
  }

  private Object redelivery(JsonNode input) {
    try (var fixture = new IngestFixture(services)) {
      fixture.published();
      var execute = fixture.recurring("공지");
      fixture.handle(execute);
      var original = fixture.changes.results(execute);
      for (int i = 1; i < input.path("deliveries").intValue(); i++) fixture.handle(execute);
      return Map.of(
          "writes",
          fixture.changes.records(),
          "sameResultEvent",
          original.equals(fixture.changes.results(execute)));
    }
  }

  private Object deleted(JsonNode input) {
    try (var fixture = new IngestFixture(services)) {
      fixture.published();
      if (input.path("deleted").booleanValue()) {
        services
            .db()
            .sql("UPDATE project_data_state SET write_state='DELETED' WHERE project_id=?")
            .param(fixture.changes.project)
            .update();
      }
      fixture.handle(fixture.recurring("공지"));
      var state = services.receipts().find(fixture.changes.project).writeState();
      return Map.of("writes", fixture.changes.records(), "recreated", !"DELETED".equals(state));
    }
  }

  private Object changedBody(JsonNode input) {
    try (var fixture = new IngestFixture(services)) {
      fixture.published();
      var execute = fixture.recurring("공지");
      fixture.handle(execute);
      long before = fixture.changes.records();
      payload(execute).put("connector_revision", 3);
      boolean replayed = true;
      try {
        fixture.handle(execute);
      } catch (ReceiptService.RequestChanged conflict) {
        replayed = false;
      }
      return Map.of("newWrites", fixture.changes.records() - before, "replayedSuccess", replayed);
    }
  }

  private Object closed(JsonNode input) {
    try (var fixture = new IngestFixture(services)) {
      fixture.published();
      fixture.handle(revision(fixture));
      var prepare = fixture.changes.command("schema.prepare");
      payload(prepare).put("schema_version", 2);
      fixture.handle(prepare);
      if (input.path("closed").booleanValue()) {
        fixture.handle(fixture.changes.command("dataset-end-change"));
      }
      var execute = fixture.execute(input.path("mode").stringValue(), fixture.changes.change, "공지");
      payload(execute).put("schema_version", 2);
      fixture.handle(execute);
      return Map.of("writes", fixture.changes.records());
    }
  }

  static ObjectNode revision(IngestFixture fixture) {
    var begin = fixture.changes.initial();
    payload(begin)
        .put("change_type", "SCHEMA_REVISION")
        .put("expected_schema_version", 1)
        .put("target_schema_version", 2);
    ((ObjectNode) payload(begin).get("target_connector_revisions").get(0)).put("schema_version", 2);
    return begin;
  }

  private static long emptyIssues(IngestFixture fixture, ObjectNode execute) {
    return fixture.issues(execute).stream()
        .filter(issue -> "EMPTY_EXTRACTION".equals(issue.path("error").path("code").stringValue()))
        .count();
  }
}
