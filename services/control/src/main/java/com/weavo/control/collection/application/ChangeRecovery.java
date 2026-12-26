package com.weavo.control.collection.application;

import com.weavo.control.job.application.JobLedger;
import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import java.sql.Timestamp;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** OPEN으로 확인한 변경 안에서만 검증한 규칙을 적용하고 실패한 연결을 다시 수집한다. */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class ChangeRecovery {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final JobLedger ledger;
  private final CollectionSummary summary;
  private final RevisionFinish revisions;
  private final int window;

  public ChangeRecovery(
      JdbcClient db,
      ObjectMapper json,
      JobLedger ledger,
      CollectionSummary summary,
      RevisionFinish revisions,
      @Value("${weavo.collection.start-window-seconds:600}") int window) {
    this.db = db;
    this.json = json;
    this.ledger = ledger;
    this.summary = summary;
    this.revisions = revisions;
    this.window = window;
  }

  record Plan(
      UUID repair,
      UUID change,
      UUID project,
      UUID analysis,
      UUID source,
      UUID link,
      UUID collection,
      boolean synced,
      boolean shared,
      JsonNode target,
      JsonNode config,
      ObjectNode original,
      JsonNode syncRequest) {
    int version() {
      return target.get("schema_version").intValue();
    }

    int current() {
      return target.get("connector_revision").intValue();
    }

    boolean initial() {
      return "INITIAL".equals(original.get("execution_reason").stringValue());
    }
  }

  // 결과 수신과 재수집 직전에 같은 대상·실패 근거·승인 버전을 다시 잠가 확인한다.
  Plan lock(UUID source, UUID syncJob) {
    var plan =
        db.sql(
                """
                SELECT d.analysis_job_id,d.change_job_id,c.project_id,c.analysis_id,i.project_source_id,
                       d.collection_job_id,d.status='SYNCED',d.project_source_id IS NULL,
                       t, a.candidate_settings->'source_configs'->0, o.payload->'payload',cmd.payload->'payload'
                FROM source_repair d
                JOIN source_issue i ON i.issue_id=d.issue_id AND i.resolved_at IS NULL
                  AND i.evidence->>'collection_job_id'=d.collection_job_id::text
                  AND i.evidence->>'source_job_id'=d.source_job_id::text
                JOIN job_execution_link l ON l.request_job_id=d.change_job_id AND l.collection_job_id=d.collection_job_id
                  AND l.project_source_id=i.project_source_id AND l.status='NEEDS_REVIEW'
                JOIN approved_change c ON c.change_job_id=d.change_job_id AND c.end_confirmed_at IS NULL
                JOIN project p ON p.current_job_id=c.change_job_id AND p.current_analysis_id=c.analysis_id
                  AND p.project_id=c.project_id AND p.status='APPLYING'
                JOIN job parent ON parent.job_id=c.change_job_id AND parent.status='RUNNING'
                JOIN project_source s ON s.project_id=p.project_id AND s.project_source_id=l.project_source_id
                  AND s.source_id=d.source_id
                JOIN shared_source sh ON sh.source_id=d.source_id AND sh.status='ACTIVE'
                  AND sh.navigation_revision=d.navigation_revision
                JOIN job j ON j.job_id=d.analysis_job_id AND j.source_id=d.source_id
                  AND j.status='SUCCEEDED' AND j.accepted_event_id IS NOT NULL
                JOIN analysis a ON a.analysis_id=j.analysis_id AND a.status='READY' AND a.current_revision=1
                JOIN source_validation v ON v.analysis_id=a.analysis_id AND v.result_job_id=j.job_id
                  AND v.project_source_id=s.project_source_id AND v.candidate_revision=1 AND v.validation_status='PASSED'
                JOIN outbox o ON o.job_id=d.collection_job_id AND o.message_type='collection.execute'
                JOIN LATERAL jsonb_array_elements(o.payload->'payload'->'projects') t
                  ON t->>'project_source_id'=s.project_source_id::text AND t->>'collection_mode'='FULL'
                JOIN LATERAL jsonb_array_elements(c.candidate_settings->'source_configs') cfg
                  ON cfg->>'project_source_id'=s.project_source_id::text
                LEFT JOIN pending_connector pc ON pc.change_job_id=c.change_job_id AND pc.project_source_id=s.project_source_id
                LEFT JOIN job y ON y.job_id=d.sync_job_id AND y.parent_job_id=j.job_id AND y.project_id=p.project_id
                  AND y.source_id=d.source_id AND y.job_type='DATASET_APPLY'
                LEFT JOIN outbox cmd ON cmd.job_id=y.job_id AND cmd.message_type='dataset.apply' AND cmd.worker_queue='ingestion'
                WHERE d.source_id=:source AND d.recovery_job_id IS NULL
                  AND ((CAST(:sync AS uuid) IS NULL AND (d.status='VERIFIED'
                         OR (d.status='SYNCED' AND y.status='SUCCEEDED' AND y.accepted_event_id IS NOT NULL)))
                    OR (d.status='SYNCING' AND y.job_id=:sync AND y.status='QUEUED' AND y.accepted_event_id IS NULL))
                  AND ((o.payload->'payload'->>'execution_reason'='INITIAL' AND s.status='APPLYING'
                         AND s.connector_revision::text=t->>'connector_revision')
                    OR (o.payload->'payload'->>'execution_reason'='REVISION' AND s.status='ACTIVE'))
                  AND t->'connector_revision'=coalesce(to_jsonb(pc.connector_revision),cfg->'connector_revision')
                  AND t->'field_connectors'=coalesce(pc.field_connectors,cfg->'field_connectors')
                  AND a.candidate_settings->'source_configs'->0->'connector_revision'=t->'connector_revision'
                  AND a.candidate_settings->'source_configs'->0->'project_source_id'=t->'project_source_id'
                  AND (d.project_source_id=s.project_source_id OR
                    (d.project_source_id IS NULL AND NOT EXISTS(SELECT 1 FROM project_source other
                      WHERE other.source_id=d.source_id AND other.project_source_id<>s.project_source_id)))
                  AND EXISTS(SELECT 1 FROM job b WHERE b.parent_job_id=d.change_job_id AND b.status='SUCCEEDED'
                    AND b.accepted_event_id IS NOT NULL AND b.ingestion_result->>'operation'='BEGIN_CHANGE'
                    AND b.ingestion_result->>'change_state'='OPEN')
                  AND NOT EXISTS(SELECT 1 FROM job e JOIN outbox eo USING(job_id) WHERE e.parent_job_id=d.change_job_id
                    AND eo.payload->'payload'->>'operation' IN ('END_CHANGE','REPLACE'))
                FOR UPDATE OF c,p,parent,s,l,d,i,a
                """)
            .param("source", source)
            .param("sync", syncJob)
            .query((r, n) ->
                new Plan(
                    r.getObject(1, UUID.class),
                    r.getObject(2, UUID.class),
                    r.getObject(3, UUID.class),
                    r.getObject(4, UUID.class),
                    source,
                    r.getObject(5, UUID.class),
                    r.getObject(6, UUID.class),
                    r.getBoolean(7),
                    r.getBoolean(8),
                    json.readTree(r.getString(9)),
                    json.readTree(r.getString(10)),
                    (ObjectNode) json.readTree(r.getString(11)),
                    r.getString(12) == null ? null : json.readTree(r.getString(12))))
            .optional()
            .orElse(null);
    if (plan != null
        && (syncJob != null || plan.synced())
        && (plan.syncRequest() == null
            || !plan.change()
                .toString()
                .equals(plan.syncRequest().path("change_job_id").asString(""))
            || plan.version() != plan.syncRequest().path("schema_version").asInt(-1))) return null;
    return plan;
  }

  void resume(Plan plan) {
    int next = Math.incrementExact(plan.current());
    var fields = plan.config().get("field_connectors");
    var request = plan.original().deepCopy();
    var target = (ObjectNode) plan.target().deepCopy();
    target.put("connector_revision", next).set("field_connectors", fields);
    request.putArray("projects").add(target);
    if (plan.shared()) {
      request.set("navigation", plan.config().get("navigation"));
      request.put(
          "navigation_revision", Math.incrementExact(request.path("navigation_revision").asInt()));
      if (plan.initial())
        db.sql(
                """
                UPDATE shared_source SET navigation_revision=?,list_navigation_rules=CAST(? AS jsonb)
                WHERE source_id=?
                """)
            .params(
                request.path("navigation_revision").asInt(),
                request.get("navigation").toString(),
                plan.source())
            .update();
    }
    int recorded =
        db.sql(
                """
                INSERT INTO pending_connector(change_job_id,project_source_id,connector_revision,field_connectors,
                    navigation_revision,navigation_rules)
                VALUES(?,?,?,CAST(? AS jsonb),?,CAST(? AS jsonb))
                ON CONFLICT (change_job_id,project_source_id) DO UPDATE SET
                    connector_revision=excluded.connector_revision,field_connectors=excluded.field_connectors,
                    navigation_revision=excluded.navigation_revision,navigation_rules=excluded.navigation_rules
                WHERE pending_connector.connector_revision=?
                """)
            .params(
                plan.change(),
                plan.link(),
                next,
                fields.toString(),
                request.path("navigation_revision").asInt(),
                request.get("navigation").toString(),
                plan.current())
            .update();
    if (recorded != 1) throw new IllegalStateException("Pending connector changed");
    var job = UUID.randomUUID();
    var now = db.sql("SELECT clock_timestamp()").query(Timestamp.class).single().toInstant();
    ledger.enqueue(
        plan.project(),
        plan.source(),
        plan.analysis(),
        new CommandEnvelope<>(
            1,
            "collection.execute",
            job.toString(),
            plan.change().toString(),
            now.toString(),
            now.plusSeconds(window).toString(),
            request));
    db.sql("INSERT INTO job_project_result(job_id,project_source_id,status) VALUES(?,?,'QUEUED')")
        .params(job, plan.link())
        .update();
    int linked =
        db.sql(
                """
                UPDATE job_execution_link SET collection_job_id=?,status='QUEUED'
                WHERE request_job_id=? AND collection_job_id=? AND project_source_id=? AND status='NEEDS_REVIEW'
                """)
            .params(job, plan.change(), plan.collection(), plan.link())
            .update();
    if (linked != 1) throw new IllegalStateException("Lost pending collection");
    db.sql("UPDATE source_repair SET recovery_job_id=?,status='COLLECTING' WHERE analysis_job_id=?")
        .params(job, plan.repair())
        .update();
  }

  // 공개가 먼저 커밋된 경우 새 규칙이나 새 적재를 발행하지 않고 원래 적재의 receipt를 확인한다.
  boolean requestReceipt(Plan plan, JsonNode result) {
    var details = result.path("error").path("details");
    if (!plan.initial()
        || plan.shared()
        || !plan.link().toString().equals(details.path("project_source_id").asString(""))
        || !details.path("connector_revision").equals(plan.target().get("connector_revision"))
        || !details.path("schema_version").equals(plan.target().get("schema_version")))
      return false;
    return db.sql(
                """
                UPDATE outbox o SET next_attempt_at=clock_timestamp()
                FROM job j JOIN job_project_result r ON r.ingestion_job_id=j.job_id AND r.job_id=j.parent_job_id
                WHERE j.job_id=o.job_id AND j.job_id::text=? AND j.parent_job_id=? AND j.project_id=?
                  AND j.source_id=? AND r.project_source_id=? AND j.job_type='INGESTION'
                  AND j.accepted_event_id IS NULL AND j.status IN ('QUEUED','RUNNING')
                  AND o.message_type='ingestion.execute' AND o.worker_queue='ingestion'
                  AND o.payload->>'job_id'=j.job_id::text AND o.payload->>'parent_job_id'=j.parent_job_id::text
                  AND o.payload->'payload'->>'change_job_id'=? AND o.payload->'payload'->>'mode' IN ('APPEND','APPROVED_SOURCE_APPEND')
                  AND o.payload->'payload'->>'project_source_id'=r.project_source_id::text
                  AND o.payload->'payload'->>'connector_revision'=? AND o.payload->'payload'->>'schema_version'=?
                """)
            .params(
                details.path("ingestion_job_id").asString(""),
                plan.collection(),
                plan.project(),
                plan.source(),
                plan.link(),
                plan.change().toString(),
                Integer.toString(plan.current()),
                Integer.toString(plan.version()))
            .update()
        == 1;
  }

  private record Failed(UUID change, UUID link, UUID collection, boolean revision) {}

  boolean settle(UUID source) {
    var failed =
        db.sql(
                """
                SELECT l.request_job_id,l.project_source_id,l.collection_job_id,
                       o.payload->'payload'->>'execution_reason'='REVISION'
                FROM source_repair d JOIN source_issue i ON i.issue_id=d.issue_id
                JOIN job_execution_link l ON l.request_job_id=d.change_job_id AND l.project_source_id=i.project_source_id
                  AND l.collection_job_id=d.collection_job_id AND l.status='NEEDS_REVIEW'
                JOIN outbox o ON o.job_id=l.collection_job_id AND o.message_type='collection.execute'
                WHERE d.source_id=? AND d.status IN ('STALE','NEEDS_REVIEW','APPROVAL_REQUIRED','PROJECT_REVIEW')
                LIMIT 1 FOR UPDATE OF d,l
                """)
            .param(source)
            .query((r, n) ->
                new Failed(
                    r.getObject(1, UUID.class),
                    r.getObject(2, UUID.class),
                    r.getObject(3, UUID.class),
                    r.getBoolean(4)))
            .optional()
            .orElse(null);
    if (failed == null) return false;
    if (failed.revision()) revisions.afterResult(failed.change());
    else summary.stopRepair(failed.change(), failed.link(), failed.collection());
    return true;
  }
}
