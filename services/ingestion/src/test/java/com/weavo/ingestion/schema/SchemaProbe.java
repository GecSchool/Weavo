package com.weavo.ingestion.schema;

import static com.weavo.ingestion.dataset.ChangeFixture.payload;

import com.weavo.ingestion.dataset.ChangeFixture;
import com.weavo.ingestion.job.CommandHandler;
import com.weavo.ingestion.query.SchemaQuery;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

public final class SchemaProbe {
  private final JdbcClient db;
  private final CommandHandler handler;
  private final SchemaQuery schemas;

  public SchemaProbe(JdbcClient db, CommandHandler handler) {
    this.db = db;
    this.handler = handler;
    this.schemas = new SchemaQuery(db);
  }

  public Object prepare(JsonNode input) {
    try (var fixture = new ChangeFixture(db)) {
      handle(fixture.initial());
      var prepare = fixture.command(input.path("message").stringValue());
      handle(prepare);
      var event = fixture.results(prepare).getFirst();
      return Map.of(
          "public",
          isPublic(fixture),
          "outbox",
          fixture.results(prepare).stream().map(e -> e.path("event_type").stringValue()).toList(),
          "status",
          event.path("payload").path("status").stringValue());
    }
  }

  public Object order(JsonNode input) {
    try (var fixture = new ChangeFixture(db)) {
      handle(fixture.initial());
      var prepare = fixture.command("schema.prepare");
      var orders = input.path("displayOrders");
      var fields = payload(prepare).get("schema").get("fields");
      for (int i = 1; i < orders.size(); i++) {
        SchemaPreparationTest.addField(prepare, "field" + i, orders.get(i).intValue());
      }
      ((ObjectNode) fields.get(0)).put("display_order", orders.get(0).intValue());
      handle(prepare);
      var status = fixture.results(prepare).getFirst().path("payload").path("status").stringValue();
      return Map.of("public", isPublic(fixture), "status", status);
    }
  }

  public Object closed(JsonNode input) {
    try (var fixture = new ChangeFixture(db)) {
      handle(fixture.initial());
      handle(fixture.command("dataset-end-change"));
      boolean before = isPublic(fixture);
      handle(fixture.command(input.path("message").stringValue()));
      return Map.of(
          "writes", definitions(fixture).size(), "publicChanged", before != isPublic(fixture));
    }
  }

  public Object stale(JsonNode input) {
    try (var fixture = new ChangeFixture(db)) {
      var changes =
          Map.of(
              input.path("closedJob").stringValue(),
              fixture.change,
              input.path("current").stringValue(),
              UUID.randomUUID());
      var current = changes.get(input.path("current").stringValue());
      handle(fixture.initial());
      handle(fixture.command("dataset-end-change"));
      var begin = fixture.initial();
      payload(begin).put("change_job_id", current.toString());
      handle(begin);
      handle(fixture.command("schema.prepare", current));
      var before = definitions(fixture);

      var late =
          fixture.command("schema.prepare", changes.get(input.path("incoming").stringValue()));
      ((ObjectNode) payload(late).get("schema").get("fields").get(0)).put("api_name", "late");
      handle(late);
      return Map.of("replaced", !before.equals(definitions(fixture)));
    }
  }

  private List<String> definitions(ChangeFixture fixture) {
    return db.sql(
            "SELECT s.change_job_id || ':' || f.api_name FROM project_schema s JOIN schema_field f USING(project_id,schema_version) WHERE s.project_id=? ORDER BY 1")
        .param(fixture.project)
        .query(String.class)
        .list();
  }

  private boolean isPublic(ChangeFixture fixture) {
    return schemas.active(List.of(fixture.project)).getFirst().isPublic();
  }

  private void handle(ObjectNode message) {
    handler.handle(message.toString());
  }
}
