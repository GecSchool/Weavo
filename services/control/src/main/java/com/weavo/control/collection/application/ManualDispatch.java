package com.weavo.control.collection.application;

import com.weavo.control.collection.domain.LatestRecordCoverage.Target;
import com.weavo.control.collection.infrastructure.CollectionInputs;
import com.weavo.control.collection.infrastructure.CollectionInputs.Input;
import com.weavo.control.job.application.JobLedger;
import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import com.weavo.worker.infrastructure.messaging.MessageValidation;
import java.sql.Timestamp;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class ManualDispatch {
  private static final Logger LOG = LoggerFactory.getLogger(ManualDispatch.class);
  private final JdbcClient db;
  private final ObjectMapper json;
  private final ManualExecution execution;
  private final CollectionSlots slots;
  private final CollectionInputs inputs;
  private final ActiveConnectors rules;
  private final JobLedger ledger;
  private final TransactionTemplate tx;
  private final int window;

  public ManualDispatch(
      JdbcClient db,
      ObjectMapper json,
      ManualExecution execution,
      CollectionSlots slots,
      CollectionInputs inputs,
      ActiveConnectors rules,
      JobLedger ledger,
      TransactionTemplate tx,
      @Value("${weavo.collection.start-window-seconds:600}") int window) {
    this.db = db;
    this.json = json;
    this.execution = execution;
    this.slots = slots;
    this.inputs = inputs;
    this.rules = rules;
    this.ledger = ledger;
    this.tx = tx;
    this.window = window;
  }

  record Mapping(UUID project, UUID link, int revision, int navigationRevision, JsonNode rules) {}

  public boolean dispatch(UUID source) {
    List<Mapping> targets =
        tx.execute(t -> {
          var busy = execution.joinRunning(source);
          boolean scheduled = slots.pending(source);
          if (!scheduled && !waiting(source)) return List.of();
          var active = mappings(source);
          if (active.isEmpty()) {
            if (!held(source)) slots.ignore(source);
            return List.of();
          }
          if (busy != null) {
            if (scheduled) slots.joinIfCovered(source, busy);
            return List.of();
          }
          return active;
        });
    if (targets == null || targets.isEmpty()) return false;

    // 스키마·최신값 내부 HTTP는 두 DB 트랜잭션 사이에서 실행한다.
    Map<UUID, Input> data;
    try {
      data =
          inputs.load(
              source, targets.stream().map(s -> new Target(s.project(), s.link())).toList());
    } catch (RuntimeException unavailable) {
      LOG.warn(
          "Deferring collection inputs for source {} ({})",
          source,
          unavailable.getClass().getSimpleName());
      return false;
    }
    return Boolean.TRUE.equals(
        tx.execute(t -> {
          execution.lock(source);
          boolean manual = waiting(source);
          if ((!manual && !slots.pending(source))
              || execution.busyCollection(source) != null
              || !targets.equals(mappings(source))) return false;
          var job = enqueue(source, targets, data, manual ? "MANUAL" : "SCHEDULED", null);
          if (job == null) return false;
          execution.attach(source, job);
          slots.attach(source, job);
          return true;
        }));
  }

  // 공유 탐색은 전부, 커넥터는 해당 연결만 보류한다. 보류 중인 수동 요청은 대기열에 남긴다.
  private static final String AVAILABLE =
      """

      AND NOT EXISTS (SELECT 1 FROM source_repair d
        WHERE d.source_id=s.source_id AND (d.project_source_id IS NULL OR d.project_source_id=s.project_source_id)
          AND d.status IN ('ANALYZING','VERIFIED','SYNCING','SYNCED'))
      AND NOT EXISTS (SELECT 1 FROM revision_preparation v
        WHERE v.change_job_id=p.current_job_id AND v.status IN ('READY','REPLACING','ENDING'))
      """;

  private boolean held(UUID source) {
    return db.sql(
            """
            SELECT EXISTS(SELECT 1 FROM source_repair WHERE source_id=?
              AND status IN ('ANALYZING','VERIFIED','SYNCING','SYNCED'))
              OR EXISTS(SELECT 1 FROM project_source s JOIN project p USING(project_id)
                JOIN revision_preparation v ON v.change_job_id=p.current_job_id
                WHERE s.source_id=? AND v.status IN ('READY','REPLACING','ENDING'))
            """)
        .params(source, source)
        .query(Boolean.class)
        .single();
  }

  private boolean waiting(UUID source) {
    return db.sql(
            """
            SELECT EXISTS(SELECT 1 FROM job j JOIN job_project_result r USING(job_id)
              JOIN project_source s USING(project_source_id)
              JOIN project p ON p.project_id=s.project_id
              WHERE s.source_id=? AND p.status NOT IN ('DELETING','DELETE_FAILED') AND s.status='ACTIVE'
                AND j.job_type='MANUAL' AND j.status='RUNNING' AND r.status='QUEUED'
            """
                + AVAILABLE
                + ")")
        .param(source)
        .query(Boolean.class)
        .single();
  }

  private List<Mapping> mappings(UUID source) {
    return db.sql(
            """
            SELECT s.project_id,s.project_source_id,s.connector_revision,a.navigation_revision,a.list_navigation_rules::text
              FROM shared_source a JOIN project_source s USING(source_id)
              JOIN project p ON p.project_id=s.project_id
              WHERE a.source_id=? AND a.status='ACTIVE' AND s.status='ACTIVE'
                AND p.status NOT IN ('DELETING','DELETE_FAILED')
            """
                + AVAILABLE
                + " ORDER BY s.project_source_id FOR SHARE OF s,p")
        .param(source)
        .query((r, n) ->
            new Mapping(
                r.getObject(1, UUID.class),
                r.getObject(2, UUID.class),
                r.getInt(3),
                r.getInt(4),
                json.readTree(r.getString(5))))
        .list();
  }

  UUID enqueue(
      UUID source, List<Mapping> targets, Map<UUID, Input> data, String reason, UUID analysis) {
    var first = targets.getFirst();
    var payload =
        json.createObjectNode()
            .put("source_id", source.toString())
            .put("execution_reason", reason)
            .put("navigation_revision", first.navigationRevision());
    MessageValidation.navigation(first.rules(), "$.navigation");
    payload.set("navigation", first.rules());
    var projects = payload.putArray("projects");
    boolean full = false;
    for (var target : targets) {
      var input = data.get(target.link());
      if (input == null || target.revision() < 1) return null;
      var connectors = rules.load(target.link(), input.version(), target.revision());
      var fields = new HashSet<String>();
      for (var f : input.schema().path("fields")) fields.add(f.path("field_id").asString(""));
      if (fields.isEmpty() || fields.size() != connectors.size()) return null;
      for (var c : connectors) if (!fields.remove(c.get("field_id").stringValue())) return null;
      MessageValidation.fieldConnectors(connectors, "$.field_connectors");
      boolean empty = input.latest().isEmpty();
      full |= empty;
      var item =
          projects
              .addObject()
              .put("project_id", target.project().toString())
              .put("project_source_id", target.link().toString())
              .put("schema_version", input.version())
              .put("connector_revision", target.revision())
              .put("collection_mode", empty ? "FULL" : "INCREMENTAL");
      item.set("schema", input.schema());
      item.set("field_connectors", connectors);
      item.set("latest_records", input.latest());
    }
    payload.put("max_duration_seconds", !"SCHEDULED".equals(reason) && !full ? 60 : 300);
    var job = UUID.randomUUID();
    var now = db.sql("SELECT clock_timestamp()").query(Timestamp.class).single().toInstant();
    ledger.enqueue(
        null,
        source,
        analysis,
        new CommandEnvelope<>(
            1,
            "collection.execute",
            job.toString(),
            null,
            now.toString(),
            now.plusSeconds(window).toString(),
            payload));
    for (var target : targets) {
      db.sql("INSERT INTO job_project_result(job_id,project_source_id,status) VALUES(?,?,'QUEUED')")
          .params(job, target.link())
          .update();
    }
    return job;
  }
}
