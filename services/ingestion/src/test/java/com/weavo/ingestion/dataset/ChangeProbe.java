package com.weavo.ingestion.dataset;

import static com.weavo.ingestion.dataset.ChangeFixture.payload;
import static com.weavo.ingestion.dataset.ChangeFixture.source;

import com.weavo.ingestion.job.CommandHandler;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

public final class ChangeProbe {
  private final JdbcClient db;
  private final CommandHandler handler;

  public ChangeProbe(JdbcClient db, CommandHandler handler) {
    this.db = db;
    this.handler = handler;
  }

  public Object open(JsonNode input) {
    try (var fixture = new ChangeFixture(db)) {
      fixture.publish(1);
      var begin = fixture.command(input.path("message").stringValue());
      handler.handle(begin.toString());
      return Map.of(
          "state",
          fixture.state(),
          "outbox",
          fixture.results(begin).stream().map(e -> e.path("event_type").stringValue()).toList());
    }
  }

  public Object end(JsonNode input) {
    try (var fixture = new ChangeFixture(db)) {
      fixture.publish(1);
      var begin = fixture.command("dataset-begin-change");
      handler.handle(begin.toString());
      var added = source(begin, "add_project_source_ids");
      var job = fixture.receipt("APPROVED_SOURCE_APPEND", "SUCCEEDED", added);
      fixture.record(added);

      var end = fixture.command(input.path("message").stringValue());
      handler.handle(end.toString());
      var appends =
          payload((tools.jackson.databind.node.ObjectNode) fixture.results(end).getFirst())
              .path("committed_appends");
      boolean retained =
          fixture.records() == 1
              && appends.size() == 1
              && added.toString().equals(appends.get(0).path("project_source_id").stringValue())
              && job.toString().equals(appends.get(0).path("job_id").stringValue());
      return Map.of("state", fixture.state(), "committedAppendsRetained", retained);
    }
  }
}
