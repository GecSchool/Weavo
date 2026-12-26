package com.weavo.control.collection.application;

import com.weavo.control.collection.domain.LatestRecordCoverage.Target;
import com.weavo.control.collection.infrastructure.CollectionInputs;
import com.weavo.control.collection.infrastructure.CollectionInputs.Input;
import com.weavo.control.job.application.JobLedger;
import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import com.weavo.worker.infrastructure.messaging.ContractViolationException;
import java.sql.Timestamp;
import java.util.ArrayList;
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
public class RepairRequests {
  private static final Logger LOG = LoggerFactory.getLogger(RepairRequests.class);
  private final JdbcClient db;
  private final ObjectMapper json;
  private final ManualExecution execution;
  private final ActiveConnectors rules;
  private final PendingRepairInputs changes;
  private final CollectionInputs inputs;
  private final JobLedger ledger;
  private final TransactionTemplate tx;
  private final String bucket;
  private final int window;

  public RepairRequests(
      JdbcClient db,
      ObjectMapper json,
      ManualExecution execution,
      ActiveConnectors rules,
      PendingRepairInputs changes,
      CollectionInputs inputs,
      JobLedger ledger,
      TransactionTemplate tx,
      @Value("${weavo.aws.bucket:${WEAVO_S3_BUCKET:weavo-local-artifacts}}") String bucket,
      @Value("${weavo.collection.start-window-seconds:600}") int window) {
    this.db = db;
    this.json = json;
    this.execution = execution;
    this.rules = rules;
    this.changes = changes;
    this.inputs = inputs;
    this.ledger = ledger;
    this.tx = tx;
    this.bucket = bucket;
    this.window = window;
  }

  record Failure(
      UUID issue,
      UUID collection,
      UUID source,
      UUID project,
      UUID link,
      String code,
      JsonNode evidence,
      int navigationRevision,
      JsonNode navigation) {
    boolean shared() {
      return "SOURCE".equals(evidence.path("scope").asString(""));
    }
  }

  record Connection(
      UUID project, UUID link, int version, int revision, JsonNode connectors, JsonNode sample) {}

  private record Link(UUID project, UUID link, int revision, Integer version, boolean changing) {}

  private record Plan(Failure failure, List<Link> links) {}

  public boolean dispatch(UUID source) {
    var plan = tx.execute(t -> pending(source));
    if (plan == null) return Boolean.TRUE.equals(tx.execute(t -> dispatchChange(source)));
    var targets = plan.links().stream().map(l -> new Target(l.project(), l.link())).toList();
    Map<UUID, Input> data;
    try {
      data = inputs.load(source, targets);
    } catch (RuntimeException unavailable) {
      LOG.warn(
          "Deferring repair inputs for source {} ({})",
          source,
          unavailable.getClass().getSimpleName());
      return false;
    }
    return Boolean.TRUE.equals(
        tx.execute(t -> {
          if (!plan.equals(pending(source)) || data.size() != targets.size()) return false;
          var connections = new ArrayList<Connection>();
          for (var link : plan.links()) {
            var input = data.get(link.link());
            if (input == null || (link.version() != null && link.version() != input.version()))
              return false;
            var connectors = rules.load(link.link(), input.version(), link.revision());
            var sample = input.latest().isEmpty() ? approvedSample(link, input) : null;
            connections.add(
                new Connection(
                    link.project(),
                    link.link(),
                    input.version(),
                    link.revision(),
                    connectors,
                    sample));
          }
          return enqueue(plan.failure(), connections, data, null);
        }));
  }

  // 승인 변경은 공개 DB 최신값을 조회하지 않는다. 같은 잠금 안에서 승인 기준을 읽고 요청한다.
  private boolean dispatchChange(UUID source) {
    execution.lock(source);
    if (execution.busyCollection(source) != null) return false;
    var plan = changes.find(source, null);
    if (plan == null) return false;
    return enqueue(plan.failure(), List.of(plan.connection()), plan.data(), plan.change());
  }

  // 조회 중 수집이 시작되거나 규칙·문제·참여자가 바뀌면 발행하지 않는다.
  private Plan pending(UUID source) {
    execution.lock(source);
    if (execution.busyCollection(source) != null) return null;
    var failure =
        db.sql(
                """
                SELECT i.issue_id, c.job_id, i.project_id, i.project_source_id, i.code,
                       i.evidence, a.navigation_revision, a.list_navigation_rules
                FROM shared_source a JOIN project_source s USING(source_id)
                JOIN source_issue i USING(project_source_id,project_id)
                JOIN job c ON c.source_id=a.source_id AND c.job_id::text=i.evidence->>'collection_job_id'
                JOIN outbox o ON o.job_id=c.job_id AND o.message_type='collection.execute'
                JOIN job_project_result r ON r.job_id=c.job_id AND r.project_source_id=i.project_source_id
                JOIN LATERAL jsonb_array_elements(o.payload->'payload'->'projects') target
                  ON target->>'project_source_id'=s.project_source_id::text
                    AND target->>'project_id'=s.project_id::text
                WHERE a.source_id=? AND a.status='ACTIVE' AND s.status='ACTIVE'
                  AND i.resolved_at IS NULL AND c.accepted_event_id IS NOT NULL
                  AND i.evidence->>'source_job_id' IN (c.job_id::text,r.ingestion_job_id::text)
                  AND i.evidence->>'scope' IN ('SOURCE','PROJECT_SOURCE')
                  AND (i.code='NAVIGATION_FAILED' OR (i.evidence->>'scope'='PROJECT_SOURCE'
                    AND i.code IN ('FIELD_EXTRACTION_FAILED','TYPE_CONVERSION_FAILED','PARSER_FAILED')))
                  AND c.job_type='COLLECTION' AND c.status IN ('SUCCEEDED','PARTIAL','FAILED')
                  AND c.collection_stop_reason NOT IN ('ACCESS_BLOCKED','CANCELLED','TECHNICAL_FAILURE')
                  AND o.payload->'payload'->>'execution_reason' IN ('MANUAL','SCHEDULED')
                  AND o.payload->'payload'->>'navigation_revision'=a.navigation_revision::text
                  AND target->>'connector_revision'=s.connector_revision::text
                  AND NOT EXISTS (
                    SELECT 1 FROM job newer JOIN job_project_result nr USING(job_id)
                    WHERE newer.job_type='COLLECTION' AND nr.project_source_id=s.project_source_id
                      AND newer.job_id<>c.job_id AND newer.created_at>=c.created_at)
                  AND NOT EXISTS (
                    SELECT 1 FROM source_repair d WHERE d.source_id=a.source_id
                      AND (d.status IN ('ANALYZING','VERIFIED','SYNCING','SYNCED','COLLECTING') OR (d.collection_job_id=c.job_id
                        AND (d.project_source_id IS NULL OR d.project_source_id=s.project_source_id))))
                ORDER BY (i.evidence->>'scope'='SOURCE') DESC,i.occurred_at,i.issue_id
                LIMIT 1 FOR UPDATE OF i
                """)
            .param(source)
            .query((r, n) ->
                new Failure(
                    r.getObject(1, UUID.class),
                    r.getObject(2, UUID.class),
                    source,
                    r.getObject(3, UUID.class),
                    r.getObject(4, UUID.class),
                    r.getString(5),
                    json.readTree(r.getString(6)),
                    r.getInt(7),
                    json.readTree(r.getString(8))))
            .optional()
            .orElse(null);
    if (failure == null) return null;
    var links =
        db.sql(
                """
                SELECT s.project_id,s.project_source_id,s.connector_revision,
                       (target->>'schema_version')::integer,
                       EXISTS(SELECT 1 FROM approved_change a WHERE a.project_id=p.project_id
                              AND a.end_confirmed_at IS NULL)
                FROM project_source s JOIN project p USING(project_id)
                JOIN outbox o ON o.job_id=? AND o.message_type='collection.execute'
                LEFT JOIN LATERAL jsonb_array_elements(o.payload->'payload'->'projects') target
                  ON target->>'project_source_id'=s.project_source_id::text
                WHERE s.source_id=? AND s.status='ACTIVE' AND p.status NOT IN ('DELETING','DELETE_FAILED')
                  AND (? OR s.project_source_id=?)
                ORDER BY s.project_source_id FOR SHARE OF s,p
                """)
            .params(failure.collection(), source, failure.shared(), failure.link())
            .query((r, n) ->
                new Link(
                    r.getObject(1, UUID.class),
                    r.getObject(2, UUID.class),
                    r.getInt(3),
                    r.getObject(4, Integer.class),
                    r.getBoolean(5)))
            .list();
    if (links.stream().anyMatch(l -> l.changing() || l.revision() <= 0)
        || links.stream().noneMatch(l -> l.link().equals(failure.link()))) return null;
    return new Plan(failure, links);
  }

  // DB 0건일 때만 동일 연결·리비전의 승인 샘플을 사용한다. 승계된 샘플의 실제 경로를 유지한다.
  private JsonNode approvedSample(Link link, Input input) {
    return db.sql(
            """
            SELECT sample->'sample_ref'
            FROM approved_change c JOIN job j ON j.job_id=c.change_job_id AND j.project_id=c.project_id
            JOIN LATERAL jsonb_array_elements(c.candidate_settings->'source_configs') cfg
              ON cfg->>'project_source_id'=? AND cfg->>'connector_revision'=?
            JOIN LATERAL jsonb_array_elements(c.approved_samples) sample
              ON sample->>'project_source_id'=cfg->>'project_source_id'
            WHERE c.project_id=? AND c.end_confirmed_at IS NOT NULL
              AND j.job_type='CHANGE' AND j.status IN ('SUCCEEDED','PARTIAL')
              AND (sample->>'sample_revision')::integer BETWEEN 1 AND c.candidate_revision
              AND sample->'sample_ref'->>'bucket'=?
              AND sample->'sample_ref'->>'key'='analysis/'||c.analysis_id::text||'/revisions/'||
                 (sample->>'sample_revision')||'/'||(cfg->>'project_source_id')||'/'||
                 (sample->>'job_id')||'/'||(sample->>'attempt_id')||'/sample.json'
              AND NOT EXISTS (
                SELECT 1 FROM jsonb_array_elements(CAST(? AS jsonb)->'fields') field
                WHERE NOT EXISTS (
                  SELECT 1 FROM jsonb_array_elements(c.candidate_settings->'schema'->'fields') saved
                  WHERE saved->>'field_id'=field->>'field_id' AND saved->>'type'=field->>'type'
                    AND saved->'nullable'=field->'nullable'))
            ORDER BY c.end_confirmed_at DESC LIMIT 1
            """)
        .params(
            link.link().toString(),
            Integer.toString(link.revision()),
            link.project(),
            bucket,
            input.schema().toString())
        .query((r, n) -> json.readTree(r.getString(1)))
        .optional()
        .orElse(null);
  }

  private boolean enqueue(
      Failure failure, List<Connection> targets, Map<UUID, Input> data, UUID change) {
    var analysis = UUID.randomUUID();
    JsonNode payload;
    try {
      payload = RepairCommand.build(json, analysis, failure, targets, data);
    } catch (ContractViolationException invalid) {
      LOG.warn("Inconsistent repair inputs for source {}", failure.source());
      if (change == null) return false;
      payload = null;
    }
    var job = payload == null ? null : UUID.randomUUID();
    if (payload != null) {
      var project = failure.shared() ? null : failure.project();
      db.sql(
              """
              INSERT INTO analysis(analysis_id,project_id,source_id,mode,current_revision,candidate_settings,status)
              VALUES(?,?,?,?,1,CAST(? AS jsonb),'RUNNING')
              """)
          .params(
              analysis,
              project,
              failure.source(),
              payload.get("purpose").stringValue(),
              payload.get("current_candidate").toString())
          .update();
      var now = db.sql("SELECT clock_timestamp()").query(Timestamp.class).single().toInstant();
      ledger.enqueue(
          project,
          failure.source(),
          analysis,
          new CommandEnvelope<>(
              1,
              "analysis.execute",
              job.toString(),
              null,
              now.toString(),
              now.plusSeconds(window).toString(),
              payload));
      for (var target : targets) {
        db.sql(
                "INSERT INTO job_project_result(job_id,project_source_id,status) VALUES(?,?,'QUEUED')")
            .params(job, target.link())
            .update();
      }
    }
    db.sql(
            """
            INSERT INTO source_repair(issue_id,collection_job_id,source_job_id,source_id,
              project_source_id,navigation_revision,analysis_job_id,status,change_job_id)
            VALUES(?,?,?,?,?,?,?,?,?)
            """)
        .params(
            failure.issue(),
            failure.collection(),
            UUID.fromString(failure.evidence().get("source_job_id").stringValue()),
            failure.source(),
            failure.shared() ? null : failure.link(),
            failure.navigationRevision(),
            job,
            job == null ? "NEEDS_REVIEW" : "ANALYZING",
            change)
        .update();
    return job != null;
  }
}
