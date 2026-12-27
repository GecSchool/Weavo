package com.weavo.control.collection.application;

import com.weavo.control.analysis.application.AnalysisSamples;
import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.control.collection.infrastructure.CollectionInputs;
import com.weavo.worker.infrastructure.messaging.AnalysisResultValidation;
import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import com.weavo.worker.infrastructure.messaging.MessageValidation;
import java.sql.Timestamp;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 재확인은 새 규칙을 승인하지 않는다. 검증한 출처 하나에 대해 이미 승인된 v1을 재사용한다. */
@Service
public class RecheckResults {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final TransactionTemplate transactions;
  private final AnalysisSamples samples;
  private final CollectionInputs inputs;
  private final ManualExecution execution;
  private final String bucket;
  private final int window;

  public RecheckResults(
      JdbcClient db,
      ObjectMapper json,
      TransactionTemplate transactions,
      AnalysisSamples samples,
      CollectionInputs inputs,
      ManualExecution execution,
      @Value("${weavo.aws.bucket:${WEAVO_S3_BUCKET:weavo-local-artifacts}}") String bucket,
      @Value("${weavo.approval.start-window-seconds:600}") int window) {
    this.db = db;
    this.json = json;
    this.transactions = transactions;
    this.samples = samples;
    this.inputs = inputs;
    this.execution = execution;
    this.bucket = bucket;
    this.window = window;
  }

  private record Event(
      UUID id, UUID job, UUID project, UUID analysis, UUID attempt, JsonNode result) {}

  private record Request(
      UUID link, JsonNode approved, boolean published, boolean missing, boolean valid) {}

  public Outcome receive(JsonNode envelope) {
    var payload = envelope.path("payload");
    if (!"analysis.completed".equals(envelope.path("event_type").asString(""))
        || !"RECHECK_SOURCE".equals(payload.path("purpose").asString(""))) return Outcome.UNHANDLED;
    MessageValidation.eventType(envelope);
    AnalysisResultValidation.analysisCompleted(payload, "$.payload");
    var event =
        new Event(
            id(envelope, "event_id"),
            id(envelope, "job_id"),
            id(payload, "project_id"),
            id(payload, "analysis_id"),
            id(payload, "attempt_id"),
            payload);
    if (known(event)) return Outcome.DUPLICATE;
    if (!payload.get("revision").canConvertToInt() || payload.get("revision").intValue() != 1)
      return Outcome.STALE;
    var request = current(event, false);
    if (request == null) return Outcome.STALE;
    var rows = payload.get("source_results");
    if (rows.size() > 1
        || (rows.size() == 1 && !id(rows.get(0), "project_source_id").equals(request.link())))
      return Outcome.STALE;
    // S3와 Ingestion의 조회 중에는 프로젝트 잠금을 점유하지 않는다.
    boolean valid = request.valid() && passed(event, request);
    boolean restart =
        valid
            && (!request.published()
                || inputs.matchesPublishedV1(event.project(), request.approved().get("schema")));
    return transactions.execute(tx -> {
      var locked = current(event, true);
      if (locked == null) return known(event) ? Outcome.DUPLICATE : Outcome.STALE;
      if (!request.equals(locked))
        throw new IllegalStateException("Recheck target changed while validating");
      if (!accept(event, request, restart)) return Outcome.STALE;
      if (restart) {
        if (request.missing()) begin(event, request);
        else execution.queue(event.project(), List.of(request.link()), event.job());
      }
      return Outcome.ACCEPTED;
    });
  }

  private static UUID id(JsonNode row, String key) {
    return UUID.fromString(row.get(key).stringValue());
  }

  private boolean known(Event event) {
    return db.sql(
            "SELECT EXISTS(SELECT 1 FROM job WHERE job_id=? AND accepted_event_id IS NOT NULL)")
        .param(event.job())
        .query(Boolean.class)
        .single();
  }

  private Request current(Event event, boolean lock) {
    String sql =
        """
        SELECT s.project_source_id,a.candidate_settings::text,
               p.status='ACTIVE' OR EXISTS (SELECT 1 FROM project_source active
                 WHERE active.project_id=p.project_id AND active.status='ACTIVE'),
               s.status='NEEDS_REVIEW',
               p.current_job_id IS NULL AND p.status IN ('ACTIVE','NEEDS_REVIEW')
                 AND i.resolved_at IS NULL AND i.recheck_allowed AND i.code IN ('EMPTY_LIST','EMPTY_EXTRACTION')
                 AND i.project_source_id=s.project_source_id AND i.project_id=p.project_id
                 AND s.source_id=q.source_id AND sh.navigation_revision=q.navigation_revision AND sh.status='ACTIVE'
                 AND a.candidate_settings->'schema'=c.candidate_settings->'schema'
                 AND a.candidate_settings->'source_configs'->0->>'connector_revision'=s.connector_revision::text
                 AND a.candidate_settings->'source_configs'->0->>'project_source_id'=s.project_source_id::text
                 AND c.candidate_settings->'source_configs' @> (a.candidate_settings->'source_configs')
                 AND s.status IN ('ACTIVE','NEEDS_REVIEW')
        FROM source_recheck q JOIN job j USING(job_id) JOIN job_project_result r USING(job_id)
        JOIN analysis a ON a.analysis_id=j.analysis_id AND a.project_id=j.project_id
        JOIN project p ON p.project_id=j.project_id
        JOIN project_source s ON s.project_source_id=r.project_source_id AND s.project_id=p.project_id
        JOIN shared_source sh ON sh.source_id=s.source_id
        JOIN source_issue i ON i.issue_id=q.issue_id
        JOIN approved_change c ON c.change_job_id=q.change_job_id AND c.project_id=p.project_id
        JOIN outbox o ON o.job_id=j.job_id AND o.message_type='analysis.execute' AND o.worker_queue='analysis'
        WHERE j.job_id=? AND j.project_id=? AND j.analysis_id=? AND j.active_attempt_id=?
          AND j.job_type='ANALYSIS' AND j.status='RUNNING' AND j.accepted_event_id IS NULL
          AND j.lease_expires_at>clock_timestamp() AND j.run_deadline>clock_timestamp()
          AND a.mode='RECHECK_SOURCE' AND a.current_revision=1 AND a.status='RUNNING'
          AND c.end_confirmed_at IS NOT NULL AND p.status NOT IN ('DELETING','DELETE_FAILED')
          AND o.payload->'payload'->>'purpose'='RECHECK_SOURCE'
          AND o.payload->'payload'->'current_candidate'=a.candidate_settings
          AND o.payload->'payload'->'sources'->0->>'project_source_id'=s.project_source_id::text
        """;
    return db.sql(sql + (lock ? " FOR UPDATE OF p,j,a,s,i,sh" : ""))
        .params(event.job(), event.project(), event.analysis(), event.attempt())
        .query((r, n) ->
            new Request(
                r.getObject(1, UUID.class),
                json.readTree(r.getString(2)),
                r.getBoolean(3),
                r.getBoolean(4),
                r.getBoolean(5)))
        .optional()
        .orElse(null);
  }

  private boolean passed(Event event, Request request) {
    var result = event.result();
    var rows = result.get("source_results");
    if (!"SUCCEEDED".equals(result.get("status").stringValue())
        || rows.size() != 1
        || !result.get("error").isNull()
        || result.get("schema_change_required").booleanValue()
        || !request.approved().equals(result.get("candidate"))) return false;
    var row = rows.get(0);
    if (!"SUCCEEDED".equals(row.get("status").stringValue())
        || !"PASSED".equals(row.get("validation_status").stringValue())
        || !row.get("error").isNull()) return false;
    var fields = new HashSet<String>();
    for (var field : request.approved().get("schema").get("fields"))
      if (!fields.add(field.get("field_id").stringValue())) return false;
    if (fields.isEmpty()) return false;
    var scope =
        new AnalysisSamples.Scope(
            event.project().toString(),
            event.analysis().toString(),
            request.link().toString(),
            event.job().toString(),
            event.attempt().toString(),
            1);
    var ref = row.get("sample_ref");
    String key =
        "analysis/"
            + event.analysis()
            + "/revisions/1/"
            + request.link()
            + "/"
            + event.job()
            + "/"
            + event.attempt()
            + "/sample.json";
    if (!bucket.equals(ref.path("bucket").asString(""))
        || !key.equals(ref.path("key").asString(""))) return false;
    return !samples.read(scope, ref, fields, true).isEmpty();
  }

  private boolean accept(Event event, Request request, boolean restart) {
    var ref =
        json.createObjectNode()
            .put("bucket", bucket)
            .put(
                "key",
                "analysis/"
                    + event.analysis()
                    + "/jobs/"
                    + event.job()
                    + "/attempts/"
                    + event.attempt()
                    + "/result.json");
    String status = restart ? "SUCCEEDED" : "FAILED";
    int updated =
        db.sql(
                """
                UPDATE job SET status=?,completed_at=clock_timestamp(),accepted_event_id=?,
                  accepted_result_ref=CAST(? AS jsonb),lease_expires_at=NULL
                WHERE job_id=? AND active_attempt_id=? AND lease_expires_at>clock_timestamp()
                  AND run_deadline>clock_timestamp() AND accepted_event_id IS NULL
                  AND NOT EXISTS(SELECT 1 FROM received_event WHERE event_id=?)
                """)
            .params(status, event.id(), ref.toString(), event.job(), event.attempt(), event.id())
            .update();
    if (updated == 0) return false;
    db.sql("INSERT INTO received_event(event_id,job_id,attempt_id) VALUES(?,?,?)")
        .params(event.id(), event.job(), event.attempt())
        .update();
    db.sql("UPDATE analysis SET status=? WHERE analysis_id=?")
        .params(restart ? "READY" : "FAILED", event.analysis())
        .update();
    var failure = samples.error(event.result().get("error"));
    if (!restart && failure.isNull()) {
      failure =
          json.createObjectNode()
              .put("code", "VALIDATION_FAILED")
              .put("message", "기존 승인 설정으로 재확인을 완료하지 못했습니다.");
      ((tools.jackson.databind.node.ObjectNode) failure).putObject("details");
    }
    var error = restart ? null : failure.toString();
    db.sql(
            """
            UPDATE job_project_result SET status=?,completed_at=clock_timestamp(),error=CAST(? AS jsonb)
            WHERE job_id=? AND project_source_id=?
            """)
        .params(status, error, event.job(), request.link())
        .update();
    db.sql(
            """
            INSERT INTO source_validation(analysis_id,candidate_revision,project_source_id,validation_status,
              sample_ref,sample_revision,result_status,result_error,result_job_id,result_attempt_id)
            VALUES(?,1,?,?,CAST(? AS jsonb),?,?,CAST(? AS jsonb),?,?)
            """)
        .params(
            event.analysis(),
            request.link(),
            restart ? "PASSED" : "UNVERIFIABLE",
            restart
                ? event.result().get("source_results").get(0).get("sample_ref").toString()
                : null,
            restart ? 1 : null,
            status,
            error,
            event.job(),
            event.attempt())
        .update();
    return true;
  }

  private void begin(Event event, Request request) {
    var parent = UUID.randomUUID();
    var child = UUID.randomUUID();
    var link = request.link().toString();
    var sample = json.createArrayNode();
    sample
        .addObject()
        .put("project_source_id", link)
        .put("sample_revision", 1)
        .put("job_id", event.job().toString())
        .put("attempt_id", event.attempt().toString())
        .set("sample_ref", event.result().get("source_results").get(0).get("sample_ref"));
    db.sql(
            """
            INSERT INTO job(job_id,project_id,analysis_id,job_type,status,started_at)
            VALUES(?,?,?,'CHANGE','RUNNING',clock_timestamp())
            """)
        .params(parent, event.project(), event.analysis())
        .update();
    db.sql(
            """
            INSERT INTO approved_change(change_job_id,project_id,analysis_id,candidate_revision,candidate_settings,approved_samples)
            VALUES(?,?,?,1,CAST(? AS jsonb),CAST(? AS jsonb))
            """)
        .params(
            parent,
            event.project(),
            event.analysis(),
            request.approved().toString(),
            sample.toString())
        .update();
    var payload =
        json.createObjectNode()
            .put("operation", "BEGIN_CHANGE")
            .put("change_job_id", parent.toString())
            .put("project_id", event.project().toString())
            .put("change_type", request.published() ? "SOURCE_CHANGE" : "INITIAL")
            .put("target_schema_version", 1);
    if (request.published()) payload.put("expected_schema_version", 1);
    else payload.putNull("expected_schema_version");
    payload.putArray("target_project_source_ids").add(link);
    var add = payload.putArray("add_project_source_ids");
    if (request.published()) add.add(link);
    payload.putArray("delete_project_source_ids");
    payload
        .putArray("target_connector_revisions")
        .addObject()
        .put("project_source_id", link)
        .put("schema_version", 1)
        .set(
            "connector_revision",
            request.approved().get("source_configs").get(0).get("connector_revision"));
    var now = db.sql("SELECT clock_timestamp()").query(Timestamp.class).single().toInstant();
    var command =
        new CommandEnvelope<>(
            1,
            "dataset.apply",
            child.toString(),
            parent.toString(),
            now.toString(),
            now.plusSeconds(window).toString(),
            payload);
    db.sql(
            """
            INSERT INTO job(job_id,parent_job_id,project_id,analysis_id,job_type,status)
            VALUES(?,?,?,?,'DATASET_APPLY','QUEUED')
            """)
        .params(child, parent, event.project(), event.analysis())
        .update();
    db.sql(
            """
            INSERT INTO outbox(event_id,job_id,message_type,worker_queue,payload)
            VALUES(?,?,'dataset.apply','ingestion',CAST(? AS jsonb))
            """)
        .params(UUID.randomUUID(), child, json.writeValueAsString(command))
        .update();
    db.sql("UPDATE project_source SET status='APPLYING' WHERE project_source_id=?")
        .param(request.link())
        .update();
    db.sql(
            "UPDATE project SET status='APPLYING',current_analysis_id=?,current_job_id=? WHERE project_id=?")
        .params(event.analysis(), parent, event.project())
        .update();
  }
}
