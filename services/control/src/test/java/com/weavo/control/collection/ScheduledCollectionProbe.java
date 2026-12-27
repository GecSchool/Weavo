package com.weavo.control.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.control.collection.application.CollectionResults;
import com.weavo.control.collection.application.CollectionSlots;
import com.weavo.control.collection.application.ManualRequests;
import com.weavo.control.collection.domain.LatestRecordCoverage.Target;
import com.weavo.control.collection.infrastructure.CollectionInputs.Input;
import com.weavo.control.job.application.WorkerLeases;
import com.weavo.testing.Messages;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 정기 신호의 중복 판정, 실제 수집 작업과 슬롯의 연결을 DB에서 확인한다. */
public record ScheduledCollectionProbe(
    ManualCollectionProbe manual,
    CollectionSlots slots,
    WorkerLeases leases,
    CollectionResults results,
    String scheduledQueue) {

  private record Setup(UUID source, UUID owner, List<Target> targets, Map<UUID, Input> values) {
    List<Target> ordered() {
      return targets.stream()
          .sorted(Comparator.comparing(t -> t.projectSourceId().toString()))
          .toList();
    }
  }

  public Object observe(JsonNode input) {
    return manual
        .transactions()
        .execute(tx -> {
          tx.setRollbackOnly();
          var setup = setup(input.path("latest"));
          var source = setup.source();
          var event = signal(source);
          var time = Instant.parse(event.path("payload").get("scheduled_at").stringValue());
          if (!input.path("active").asBoolean(true)) {
            manual
                .db()
                .sql("UPDATE project SET status='DELETING' WHERE project_id=?")
                .param(setup.targets().getFirst().projectId())
                .update();
            assertThat(slots.receive(event)).isFalse();
            assertThat(manual.dispatch().dispatch(source)).isFalse();
            assertThat(
                    manual
                        .db()
                        .sql(
                            """
                            SELECT ignored AND collection_job_id IS NULL FROM collection_schedule_slot
                            WHERE source_id=? AND scheduled_at=?
                            """)
                        .params(source, Timestamp.from(time))
                        .query(Boolean.class)
                        .single())
                .isTrue();
            return counts(source);
          }
          when(manual.inputs().load(source, setup.ordered())).thenReturn(setup.values());
          assertThat(slots.receive(event)).isTrue();
          assertThat(manual.dispatch().dispatch(source)).isTrue();
          var command = command(source, time, "scheduled");
          var work = command.get("payload");
          assertThat(work.get("execution_reason").stringValue()).isEqualTo("SCHEDULED");
          if (input.has("slots")) {
            for (int i = 1; i < input.get("slots").intValue(); i++) {
              finish(command);
              time = time.plus(input.get("intervalHours").longValue(), ChronoUnit.HOURS);
              ((ObjectNode) event.get("payload")).put("scheduled_at", time.toString());
              assertThat(slots.receive(event)).isTrue();
              assertThat(manual.dispatch().dispatch(source)).isTrue();
              var next = command(source, time, "scheduled");
              assertThat(next.get("job_id")).isNotEqualTo(command.get("job_id"));
              command = next;
            }
            return Map.of("jobs", manual.collections(source));
          }
          if (input.has("latest")) {
            var rows = work.get("projects");
            assertThat(rows.size()).isEqualTo(setup.targets().size());
            var modes = new ArrayList<String>();
            for (var target : setup.targets()) {
              var link = target.projectSourceId();
              var row =
                  rows.valueStream()
                      .filter(r -> link.toString().equals(r.get("project_source_id").stringValue()))
                      .findFirst()
                      .orElseThrow();
              assertThat(row.get("project_id").stringValue())
                  .isEqualTo(target.projectId().toString());
              assertThat(row.get("latest_records")).isEqualTo(setup.values().get(link).latest());
              modes.add(row.get("collection_mode").stringValue());
            }
            return Map.of(
                "queue",
                scheduledQueue,
                "seconds",
                work.get("max_duration_seconds").intValue(),
                "modes",
                modes);
          }
          for (int i = 1; i < input.get("deliveries").intValue(); i++) {
            assertThat(slots.receive(event.deepCopy())).isFalse();
            assertThat(manual.dispatch().dispatch(source)).isFalse();
          }
          return counts(source);
        });
  }

  public void verifyRetryWithManual(ManualRequests requests) {
    manual
        .transactions()
        .executeWithoutResult(tx -> {
          tx.setRollbackOnly();
          var setup = setup(manual.json().nullNode());
          var source = setup.source();
          var event = signal(source);
          var time = Instant.parse(event.path("payload").get("scheduled_at").stringValue());
          when(manual.inputs().load(source, setup.ordered()))
              .thenThrow(new IllegalStateException("Ingestion unavailable"))
              .thenReturn(setup.values());
          assertThat(slots.receive(event)).isTrue();
          assertThat(manual.dispatch().dispatch(source)).isFalse();
          assertThat(manual.collections(source)).isZero();
          assertThat(
                  manual
                      .db()
                      .sql(
                          """
                          SELECT collection_job_id IS NULL AND NOT ignored FROM collection_schedule_slot WHERE source_id=?
                          """)
                      .param(source)
                      .query(Boolean.class)
                      .single())
              .isTrue();
          var target = setup.targets().getFirst();
          var request =
              (ManualRequests.Accepted)
                  requests.request(setup.owner(), target.projectId(), target.projectSourceId());
          assertThat(manual.dispatch().dispatch(source)).isTrue();
          var command = command(source, time, "priority");
          assertThat(command.path("payload").get("execution_reason").stringValue())
              .isEqualTo("MANUAL");
          var job = UUID.fromString(command.get("job_id").stringValue());
          assertThat(manual.linked(request.jobId(), job, target.projectSourceId())).isTrue();
          // 진행 중인 수집이 모든 활성 대상을 포함하면 다음 신호도 같은 작업을 참조한다.
          var next = time.plus(12, ChronoUnit.HOURS);
          ((ObjectNode) event.get("payload")).put("scheduled_at", next.toString());
          assertThat(slots.receive(event)).isTrue();
          assertThat(manual.dispatch().dispatch(source)).isFalse();
          assertThat(command(source, next, "priority")).isEqualTo(command);
          assertThat(counts(source)).containsEntry("jobs", 1).containsEntry("latestReads", 2);
        });
  }

  private Setup setup(JsonNode latest) {
    var example = Messages.example("collection.execute").get("payload");
    var source = manual.source(example);
    var owner = UUID.randomUUID();
    var targets = new ArrayList<Target>();
    var values = new LinkedHashMap<UUID, Input>();
    var template = example.get("projects").get(0);
    for (int i = 0; i < Math.max(1, latest.size()); i++) {
      var project = manual.project(i == 0 ? owner : UUID.randomUUID());
      var link = manual.connect(project, source, example);
      targets.add(new Target(project, link));
      var records = manual.json().createArrayNode();
      int count = latest.isArray() ? latest.get(i).intValue() : 1;
      for (int j = 0; j < count; j++) records.add(template.get("latest_records").get(j));
      values.put(link, new Input(1, template.get("schema"), records));
    }
    return new Setup(source, owner, targets, values);
  }

  private ObjectNode signal(UUID source) {
    var event = Messages.example("collection.schedule.triggered");
    ((ObjectNode) event.get("payload")).put("source_id", source.toString());
    return event;
  }

  private ObjectNode command(UUID source, Instant time, String route) {
    return manual
        .db()
        .sql(
            """
            SELECT o.payload::text FROM collection_schedule_slot s
            JOIN job j ON j.job_id=s.collection_job_id AND j.source_id=s.source_id
            JOIN outbox o ON o.job_id=j.job_id
            WHERE s.source_id=? AND s.scheduled_at=? AND NOT s.ignored AND j.job_type='COLLECTION'
              AND o.message_type='collection.execute' AND o.worker_queue=?
            """)
        .params(source, Timestamp.from(time), route)
        .query((r, n) -> (ObjectNode) manual.json().readTree(r.getString(1)))
        .single();
  }

  private Map<String, Integer> counts(UUID source) {
    int reads =
        (int)
            mockingDetails(manual.inputs()).getInvocations().stream()
                .filter(
                    i -> i.getMethod().getName().equals("load") && source.equals(i.getArgument(0)))
                .count();
    return Map.of("latestReads", reads, "jobs", manual.collections(source));
  }

  private void finish(ObjectNode command) {
    var job = UUID.fromString(command.get("job_id").stringValue());
    var attempt = UUID.randomUUID();
    assertThat(leases.claim("COLLECTION", job, attempt).status()).isEqualTo("ACQUIRED");
    var event = Messages.resultFor(command, "collection.completed");
    var payload = (ObjectNode) event.get("payload");
    var request = command.get("payload");
    payload.set("source_id", request.get("source_id"));
    payload.set("navigation_revision", request.get("navigation_revision"));
    payload
        .put("attempt_id", attempt.toString())
        .put("stop_reason", "NO_CHANGE")
        .putNull("snapshot_ref")
        .put("list_item_count", 1);
    var target = request.get("projects").get(0);
    var row = (ObjectNode) payload.get("project_results").get(0);
    row.set("project_id", target.get("project_id"));
    row.set("project_source_id", target.get("project_source_id"));
    row.put("can_ingest", false).put("normal_extracted_record_count", 1);
    assertThat(results.receive(event)).isEqualTo(Outcome.ACCEPTED);
  }
}
