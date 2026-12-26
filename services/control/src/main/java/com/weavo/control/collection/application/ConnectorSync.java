package com.weavo.control.collection.application;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import com.weavo.worker.infrastructure.messaging.MessageValidation;
import java.sql.Timestamp;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 공개 규칙과 변경 준비 규칙의 가드를 구분하고 요청과 일치하는 결과만 반영한다. */
@Service
public class ConnectorSync {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final ManualExecution execution;
  private final int window;
  private final ChangeRecovery changes;

  public ConnectorSync(
      JdbcClient db,
      ObjectMapper json,
      ManualExecution execution,
      ChangeRecovery changes,
      @Value("${weavo.ingestion.start-window-seconds:600}") int window) {
    if (window < 1) throw new IllegalArgumentException("Ingestion start window must be positive");
    this.db = db;
    this.json = json;
    this.execution = execution;
    this.changes = changes;
    this.window = window;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  void request(UUID analysisJob, UUID source, UUID project, UUID link, int version, int current) {
    request(analysisJob, source, project, link, version, current, null);
  }

  @Transactional(propagation = Propagation.MANDATORY)
  boolean dispatchChange(UUID source) {
    execution.lock(source);
    if (changes.settle(source)) return true;
    if (execution.busyCollection(source) != null) return false;
    var plan = changes.lock(source, null);
    if (plan == null) return false;
    if (!plan.synced()) {
      request(
          plan.repair(),
          source,
          plan.project(),
          plan.link(),
          plan.version(),
          plan.current(),
          plan.change());
    } else {
      var work = work(plan);
      if (plan.initial()) activate(work);
      changes.resume(plan);
    }
    return true;
  }

  private void request(
      UUID analysisJob,
      UUID source,
      UUID project,
      UUID link,
      int version,
      int current,
      UUID change) {
    if (version < 1 || current < 1) throw new IllegalArgumentException("Invalid connector version");
    var payload =
        json.createObjectNode()
            .put("project_id", project.toString())
            .put("project_source_id", link.toString())
            .put("operation", "SET_CONNECTOR_REVISION")
            .put("guard_scope", change == null ? "ACTIVE" : "CHANGE")
            .put("change_job_id", change == null ? null : change.toString())
            .put("schema_version", version)
            .put("expected_connector_revision", current)
            .put("connector_revision", Math.incrementExact(current));
    var job = UUID.randomUUID();
    var now = db.sql("SELECT clock_timestamp()").query(Timestamp.class).single().toInstant();
    var command =
        new CommandEnvelope<>(
            1,
            "dataset.apply",
            job.toString(),
            analysisJob.toString(),
            now.toString(),
            now.plusSeconds(window).toString(),
            payload);
    int created =
        db.sql(
                """
                INSERT INTO job(job_id,parent_job_id,project_id,source_id,analysis_id,job_type,status)
                SELECT ?,job_id,?,source_id,analysis_id,'DATASET_APPLY','QUEUED'
                FROM job WHERE job_id=? AND source_id=? AND (project_id=? OR (project_id IS NULL AND ?))
                  AND job_type='ANALYSIS' AND status='SUCCEEDED'
                """)
            .params(job, project, analysisJob, source, project, change != null)
            .update();
    if (created != 1) throw new IllegalStateException("Missing successful repair analysis");
    int changed =
        db.sql(
                """
                UPDATE source_repair SET status='SYNCING',sync_job_id=?
                WHERE analysis_job_id=? AND source_id=? AND (project_source_id=? OR (project_source_id IS NULL AND ?))
                  AND change_job_id IS NOT DISTINCT FROM CAST(? AS uuid)
                  AND status='VERIFIED' AND sync_job_id IS NULL
                """)
            .params(job, analysisJob, source, link, change != null, change)
            .update();
    if (changed != 1) throw new IllegalStateException("Repair is no longer ready to sync");
    db.sql(
            """
            INSERT INTO outbox(event_id,job_id,message_type,payload,worker_queue)
            VALUES(?,?,'dataset.apply',CAST(? AS jsonb),'ingestion')
            """)
        .params(UUID.randomUUID(), job, json.writeValueAsString(command))
        .update();
  }

  private record Work(
      UUID project, UUID link, int current, JsonNode request, JsonNode connectors) {}

  private static Work work(ChangeRecovery.Plan plan) {
    return new Work(
        plan.project(),
        plan.link(),
        plan.current(),
        plan.syncRequest(),
        plan.config().get("field_connectors"));
  }

  @Transactional
  public Outcome receive(JsonNode event) {
    var result = event.path("payload");
    if (!"dataset.applied".equals(event.path("event_type").asString(""))
        || !"SET_CONNECTOR_REVISION".equals(result.path("operation").asString(""))
        || !Set.of("ACTIVE", "CHANGE").contains(result.path("guard_scope").asString("")))
      return Outcome.UNHANDLED;
    MessageValidation.eventType(event);
    var job = UUID.fromString(event.get("job_id").stringValue());
    var eventId = UUID.fromString(event.get("event_id").stringValue());
    var source =
        db.sql("SELECT source_id FROM source_repair WHERE sync_job_id=?")
            .param(job)
            .query(UUID.class)
            .optional()
            .orElse(null);
    if (source == null) return Outcome.STALE;
    execution.lock(source);
    boolean pending = "CHANGE".equals(result.path("guard_scope").asString(""));
    var plan = pending ? changes.lock(source, job) : null;
    var work = pending ? (plan == null ? null : work(plan)) : current(job, source);
    if (work == null) {
      boolean accepted =
          db.sql(
                  "SELECT EXISTS(SELECT 1 FROM job WHERE job_id=? AND accepted_event_id IS NOT NULL)")
              .param(job)
              .query(Boolean.class)
              .single();
      return accepted ? Outcome.DUPLICATE : Outcome.STALE;
    }
    if (!matches(work, result)) return Outcome.STALE;
    // 승인 변경이 끝날 때까지 결과를 확정하지 않고 같은 명령과 결과의 재전달을 허용한다.
    if (!pending
        && db.sql(
                "SELECT EXISTS(SELECT 1 FROM approved_change WHERE project_id=? AND end_confirmed_at IS NULL)")
            .param(work.project())
            .query(Boolean.class)
            .single()) return Outcome.UNHANDLED;
    boolean replay =
        pending
            && "SOURCE_ALREADY_PUBLISHED".equals(result.path("error").path("code").asString(""));
    if (replay && !changes.requestReceipt(plan, result)) return Outcome.STALE;
    if (db.sql("INSERT INTO received_event(event_id,job_id) VALUES (?,?) ON CONFLICT DO NOTHING")
            .params(eventId, job)
            .update()
        == 0) return Outcome.DUPLICATE;
    String status = result.get("status").stringValue();
    boolean success = "SUCCEEDED".equals(status);
    if (success && !pending) activate(work);
    db.sql(
            """
            UPDATE job SET status=?,completed_at=clock_timestamp(),accepted_event_id=?,
              ingestion_result=CAST(? AS jsonb) WHERE job_id=?
            """)
        .params(status, eventId, json.writeValueAsString(result), job)
        .update();
    db.sql("UPDATE source_repair SET status=? WHERE sync_job_id=?")
        .params(success ? "SYNCED" : replay ? "RECONCILING" : "NEEDS_REVIEW", job)
        .update();
    return Outcome.ACCEPTED;
  }

  private Work current(UUID job, UUID source) {
    return db.sql(
            """
            SELECT s.project_id,s.project_source_id,s.connector_revision,o.payload->'payload',
                   a.candidate_settings->'source_configs'->0->'field_connectors'
            FROM source_repair d JOIN job j ON j.job_id=d.sync_job_id AND j.parent_job_id=d.analysis_job_id
            JOIN job parent ON parent.job_id=j.parent_job_id AND parent.analysis_id=j.analysis_id
            JOIN analysis a ON a.analysis_id=j.analysis_id AND a.source_id=d.source_id AND a.project_id=j.project_id
            JOIN shared_source sh ON sh.source_id=d.source_id AND sh.navigation_revision=d.navigation_revision
            JOIN project_source s ON s.project_source_id=d.project_source_id
              AND s.project_id=j.project_id AND s.source_id=sh.source_id
            JOIN project p ON p.project_id=s.project_id
            JOIN outbox o ON o.job_id=j.job_id AND o.message_type='dataset.apply' AND o.worker_queue='ingestion'
            JOIN outbox original ON original.job_id=parent.job_id AND original.message_type='analysis.execute'
            WHERE d.change_job_id IS NULL AND j.job_id=? AND j.source_id=? AND j.source_id=d.source_id AND j.job_type='DATASET_APPLY'
              AND j.status='QUEUED' AND j.accepted_event_id IS NULL AND d.status='SYNCING'
              AND parent.status='SUCCEEDED' AND parent.job_type='ANALYSIS'
              AND a.status='READY' AND a.mode='REPAIR_CONNECTOR' AND a.current_revision=1
              AND sh.status='ACTIVE' AND s.status='ACTIVE' AND p.status NOT IN ('DELETING','DELETE_FAILED')
              AND o.payload->>'job_id'=j.job_id::text AND o.payload->>'parent_job_id'=j.parent_job_id::text
              AND original.payload->'payload'->'recovery_baselines'->0->'schema_version'=o.payload->'payload'->'schema_version'
              AND jsonb_array_length(a.candidate_settings->'source_configs')=1
              AND a.candidate_settings->'source_configs'->0->>'project_source_id'=s.project_source_id::text
              AND a.candidate_settings->'source_configs'->0->>'connector_revision'=s.connector_revision::text
            FOR UPDATE OF d,j,s,p,a
            """)
        .params(job, source)
        .query((r, n) ->
            new Work(
                r.getObject(1, UUID.class),
                r.getObject(2, UUID.class),
                r.getInt(3),
                json.readTree(r.getString(4)),
                json.readTree(r.getString(5))))
        .optional()
        .orElse(null);
  }

  private static boolean matches(Work work, JsonNode result) {
    var request = work.request();
    for (var key :
        Set.of("operation", "guard_scope", "project_id", "project_source_id", "schema_version"))
      if (!request.path(key).equals(result.get(key))) return false;
    boolean change = "CHANGE".equals(request.path("guard_scope").asString(""));
    if (!request.path("change_job_id").equals(result.get("change_job_id"))
        || change == request.path("change_job_id").isNull()
        || !work.project().toString().equals(request.path("project_id").asString(""))
        || !work.link().toString().equals(request.path("project_source_id").asString(""))
        || !positive(request.path("schema_version"))
        || !positive(request.path("expected_connector_revision"))
        || request.get("expected_connector_revision").intValue() != work.current()
        || !positive(request.path("connector_revision"))
        || request.get("connector_revision").intValue() != work.current() + 1) return false;
    var revision = result.path("connector_revision");
    var error = result.path("error");
    if ("SUCCEEDED".equals(result.path("status").asString("")))
      return error.isNull() && revision.equals(request.get("connector_revision"));
    if (!"FAILED".equals(result.path("status").asString(""))) return false;
    MessageValidation.messageError(error, "$.payload.error", false);
    return (revision.isNull() || positive(revision))
        && (!error.hasNonNull("retryable") || !error.get("retryable").booleanValue())
        && (Set.of("REVISION_CONFLICT", "PROJECT_DELETED", "SOURCE_DELETED")
                .contains(error.get("code").stringValue())
            || (change
                && Set.of("CHANGE_CLOSED", "SOURCE_ALREADY_PUBLISHED")
                    .contains(error.path("code").asString(""))));
  }

  private static boolean positive(JsonNode number) {
    return number.isIntegralNumber() && number.canConvertToInt() && number.intValue() > 0;
  }

  private void activate(Work work) {
    int version = work.request().get("schema_version").intValue();
    int next = work.request().get("connector_revision").intValue();
    MessageValidation.fieldConnectors(work.connectors(), "$.field_connectors");
    int inserted =
        db.sql(
                """
                INSERT INTO field_connector(project_source_id,schema_version,field_id,connector_revision,
                  location,detail_navigation,selector,extract_type,extract_attribute,parser_code)
                SELECT ?,?,(f->>'field_id')::uuid,?,f->>'location',nullif(f->'detail_navigation','null'::jsonb),
                  f->>'selector',f->'extract'->>'type',f->'extract'->>'attribute',f->'parser'->>'code'
                FROM jsonb_array_elements(CAST(? AS jsonb)) AS f
                """)
            .params(work.link(), version, next, work.connectors().toString())
            .update();
    if (inserted == 0 || inserted != work.connectors().size())
      throw new IllegalStateException("Incomplete connector revision");
    int activated =
        db.sql(
                """
                UPDATE project_source SET connector_revision=?
                WHERE project_source_id=? AND connector_revision=?
                """)
            .params(next, work.link(), work.current())
            .update();
    if (activated != 1) throw new IllegalStateException("Connector changed during activation");
  }
}
