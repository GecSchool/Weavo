package com.weavo.control.collection.application;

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

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class RevisionFinish {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final SourceIssues issues;
  private final CollectionSummary summary;
  private final int window;

  public RevisionFinish(
      JdbcClient db,
      ObjectMapper json,
      SourceIssues issues,
      CollectionSummary summary,
      @Value("${weavo.approval.start-window-seconds:600}") int window) {
    this.db = db;
    this.json = json;
    this.issues = issues;
    this.summary = summary;
    this.window = window;
  }

  private record Change(UUID project, UUID analysis, JsonNode request) {}

  private Change lock(UUID change) {
    return db.sql(
            """
            SELECT a.project_id,a.analysis_id,o.payload->'payload'
            FROM approved_change a JOIN project p ON p.current_job_id=a.change_job_id
              AND p.project_id=a.project_id AND p.current_analysis_id=a.analysis_id
            JOIN job j ON j.job_id=a.change_job_id AND j.project_id=p.project_id AND j.analysis_id=a.analysis_id
            JOIN analysis x ON x.analysis_id=a.analysis_id AND x.mode='SCHEMA_REVISION'
            JOIN job b ON b.parent_job_id=j.job_id AND b.job_type='DATASET_APPLY'
            JOIN outbox o ON o.job_id=b.job_id AND o.message_type='dataset.apply'
            WHERE a.change_job_id=? AND a.end_confirmed_at IS NULL
              AND j.job_type='CHANGE' AND j.status='RUNNING' AND p.status='APPLYING'
              AND b.status='SUCCEEDED' AND b.accepted_event_id IS NOT NULL
              AND b.ingestion_result->>'change_state'='OPEN'
              AND o.payload->'payload'->>'operation'='BEGIN_CHANGE'
              AND o.payload->'payload'->>'change_type'='SCHEMA_REVISION'
              AND NOT EXISTS(SELECT 1 FROM revision_preparation v WHERE v.change_job_id=j.job_id)
            FOR UPDATE OF p,a,j
            """)
        .param(change)
        .query((r, n) ->
            new Change(
                r.getObject(1, UUID.class),
                r.getObject(2, UUID.class),
                json.readTree(r.getString(3))))
        .optional()
        .orElse(null);
  }

  // 공개 중인 연결의 커넥터가 아니라 변경별 승인 버전을 확인한다.
  boolean current(UUID change, UUID collection, JsonNode request) {
    var parent = lock(change);
    if (parent == null || request.path("projects").isEmpty()) return false;
    int count =
        db.sql(
                """
                SELECT count(*) FROM job c
                JOIN job_execution_link l ON l.collection_job_id=c.job_id AND l.request_job_id=c.parent_job_id
                JOIN approved_change a ON a.change_job_id=c.parent_job_id AND a.analysis_id=c.analysis_id
                JOIN outbox o ON o.job_id=c.job_id AND o.message_type='collection.execute'
                JOIN LATERAL jsonb_array_elements(o.payload->'payload'->'projects') target
                     ON target->>'project_source_id'=l.project_source_id::text
                JOIN LATERAL jsonb_array_elements(a.candidate_settings->'source_configs') cfg
                     ON cfg->>'project_source_id'=l.project_source_id::text
                JOIN LATERAL jsonb_array_elements(CAST(? AS jsonb)->'target_connector_revisions') guard
                     ON guard->>'project_source_id'=l.project_source_id::text
                LEFT JOIN pending_connector pc ON pc.change_job_id=c.parent_job_id AND pc.project_source_id=l.project_source_id
                WHERE c.job_id=? AND c.parent_job_id=? AND c.project_id=? AND c.analysis_id=?
                  AND target->>'collection_mode'='FULL' AND target->'latest_records'='[]'::jsonb
                  AND target->'schema_version'=guard->'schema_version'
                  AND cfg->'connector_revision'=guard->'connector_revision'
                  AND target->'connector_revision'=coalesce(to_jsonb(pc.connector_revision),guard->'connector_revision')
                  AND target->'field_connectors'=coalesce(pc.field_connectors,cfg->'field_connectors')
                  AND EXISTS(SELECT 1 FROM job prep JOIN outbox po ON po.job_id=prep.job_id
                     WHERE prep.parent_job_id=c.parent_job_id AND prep.status='SUCCEEDED'
                      AND prep.job_type='SCHEMA_PREPARE' AND prep.accepted_event_id IS NOT NULL
                      AND po.message_type='schema.prepare'
                      AND po.payload->'payload'->'schema'=target->'schema'
                      AND po.payload->'payload'->'schema_version'=target->'schema_version')
                """)
            .params(
                parent.request().toString(),
                collection,
                change,
                parent.project(),
                parent.analysis())
            .query(Integer.class)
            .single();
    return count == request.get("projects").size();
  }

  private record Row(
      UUID collection,
      UUID link,
      String collectionStatus,
      String targetStatus,
      String reason,
      String error,
      boolean requested,
      String writeStatus,
      Integer count,
      boolean verified,
      boolean observed,
      UUID failureJob,
      String failure) {
    boolean pending() {
      return "QUEUED".equals(collectionStatus)
          || "RUNNING".equals(collectionStatus)
          || (requested
              && (writeStatus == null
                  || "QUEUED".equals(writeStatus)
                  || "RUNNING".equals(writeStatus)));
    }

    String problem() {
      if (error != null) return error;
      if ("EMPTY_LIST".equals(reason) || "ACCESS_BLOCKED".equals(reason)) return reason;
      if (count != null && count == 0) return "EMPTY_EXTRACTION";
      if (!"SUCCEEDED".equals(collectionStatus) || !"SUCCEEDED".equals(targetStatus))
        return "COLLECTION_FAILED";
      if (!requested
          || !"SUCCEEDED".equals(writeStatus)
          || count == null
          || count < 1
          || !verified
          || observed) return "INGESTION_FAILED";
      return null;
    }
  }

  public void afterResult(UUID change) {
    var parent = lock(change);
    if (parent == null) return;
    var rows =
        db.sql(
                """
                SELECT c.job_id,r.project_source_id,c.status,r.status,c.collection_stop_reason,
                    coalesce(w.error->>'code',r.error->>'code'),r.can_ingest,j.status,
                    CASE WHEN r.can_ingest THEN w.normal_extracted_record_count ELSE r.normal_extracted_record_count END,
                    (j.accepted_event_id IS NOT NULL AND w.status='SUCCEEDED' AND j.ingestion_result->>'mode'='PREPARE'
                     AND j.ingestion_result->>'change_job_id'=c.parent_job_id::text
                     AND j.ingestion_result->>'project_source_id'=l.project_source_id::text
                     AND j.ingestion_result->'connector_revision'=coalesce(to_jsonb(pc.connector_revision),guard->'connector_revision')
                     AND j.ingestion_result->'schema_version'=guard->'schema_version'),
                    EXISTS(SELECT 1 FROM source_issue i WHERE i.project_source_id=l.project_source_id
                      AND i.evidence->>'collection_job_id'=c.job_id::text AND i.resolved_at IS NULL),
                    CASE WHEN w.error->>'code' IS NOT NULL THEN w.job_id ELSE c.job_id END,
                    CASE WHEN w.error->>'code' IS NOT NULL THEN w.error::text ELSE r.error::text END
                FROM job_execution_link l JOIN job c ON c.job_id=l.collection_job_id AND c.parent_job_id=l.request_job_id
                JOIN job_project_result r ON r.job_id=c.job_id AND r.project_source_id=l.project_source_id
                JOIN LATERAL jsonb_array_elements(CAST(? AS jsonb)->'target_connector_revisions') guard
                  ON guard->>'project_source_id'=l.project_source_id::text
                LEFT JOIN pending_connector pc ON pc.change_job_id=c.parent_job_id AND pc.project_source_id=l.project_source_id
                LEFT JOIN job j ON j.job_id=r.ingestion_job_id AND j.parent_job_id=c.job_id
                LEFT JOIN job_project_result w ON w.job_id=j.job_id AND w.project_source_id=l.project_source_id
                WHERE l.request_job_id=? ORDER BY l.project_source_id
                """)
            .params(parent.request().toString(), change)
            .query((r, n) ->
                new Row(
                    r.getObject(1, UUID.class),
                    r.getObject(2, UUID.class),
                    r.getString(3),
                    r.getString(4),
                    r.getString(5),
                    r.getString(6),
                    r.getBoolean(7),
                    r.getString(8),
                    r.getObject(9, Integer.class),
                    r.getBoolean(10),
                    r.getBoolean(11),
                    r.getObject(12, UUID.class),
                    r.getString(13)))
            .list();
    if (rows.isEmpty() || rows.size() != parent.request().get("target_project_source_ids").size())
      return;
    boolean pending = false, failed = false;
    for (var row : rows) {
      if (row.pending()) {
        pending = true;
        continue;
      }
      var problem = row.problem();
      if (problem != null) {
        if (!row.observed()) issues.open(row.collection(), parent.project(), row.link(), problem);
        if (row.failure() != null && RepairEvidence.supports(problem)) {
          issues.recordFailure(
              row.collection(), row.failureJob(), row.link(), json.readTree(row.failure()), null);
        }
      }
      summary.finishRecovery(row.collection(), problem == null);
      boolean repair = problem != null && repairable(change, row);
      if (repair) pending = true;
      else if (problem != null) failed = true;
      db.sql(
              """
              UPDATE job_execution_link SET status=? WHERE request_job_id=? AND project_source_id=?
                AND collection_job_id=?
              """)
          .params(
              problem == null ? "SUCCEEDED" : repair ? "NEEDS_REVIEW" : "FAILED",
              change,
              row.link(),
              row.collection())
          .update();
    }
    if (pending) return;
    if (failed) abandon(change);
    else
      db.sql("INSERT INTO revision_preparation(change_job_id,status) VALUES(?,'READY')")
          .param(change)
          .update();
  }

  private boolean repairable(UUID change, Row row) {
    if ("EMPTY_LIST".equals(row.reason())
        || "TECHNICAL_FAILURE".equals(row.reason())
        || "ACCESS_BLOCKED".equals(row.reason())
        || "CANCELLED".equals(row.reason())) return false;
    return db.sql(
            """
            SELECT EXISTS(SELECT 1 FROM source_issue i
              WHERE i.project_source_id=? AND i.resolved_at IS NULL
                AND i.evidence->>'collection_job_id'=? AND i.evidence->>'source_job_id' IS NOT NULL
                AND i.code IN ('FIELD_EXTRACTION_FAILED','PARSER_FAILED','TYPE_CONVERSION_FAILED','NAVIGATION_FAILED')
                AND NOT EXISTS (SELECT 1 FROM source_repair d WHERE d.change_job_id=?
                  AND d.collection_job_id::text=i.evidence->>'collection_job_id'
                  AND (d.project_source_id=i.project_source_id OR d.project_source_id IS NULL)
                  AND d.status NOT IN ('ANALYZING','VERIFIED','SYNCING','SYNCED','COLLECTING')))
            """)
        .params(row.link(), row.collection().toString(), change)
        .query(Boolean.class)
        .single();
  }

  // 일부 성공도 공개하지 않고 기존 버전을 유지한다. 종료는 Ingestion의 CLOSED 확인 후 확정한다.
  public void abandon(UUID change) {
    var parent = lock(change);
    if (parent == null) return;
    var payload =
        json.createObjectNode()
            .put("project_id", parent.project().toString())
            .put("change_job_id", change.toString())
            .put("operation", "END_CHANGE")
            .put("disposition", "ABANDONED");
    UUID end = send(change, parent.project(), parent.analysis(), payload);
    db.sql("INSERT INTO revision_preparation(change_job_id,status,end_job_id) VALUES(?,'ENDING',?)")
        .params(change, end)
        .update();
  }

  UUID send(UUID change, UUID project, UUID analysis, JsonNode payload) {
    var id = UUID.randomUUID();
    var now = db.sql("SELECT clock_timestamp()").query(Timestamp.class).single().toInstant();
    var command =
        new CommandEnvelope<>(
            1,
            "dataset.apply",
            id.toString(),
            change.toString(),
            now.toString(),
            now.plusSeconds(window).toString(),
            payload);
    db.sql(
            """
            INSERT INTO job(job_id,parent_job_id,project_id,analysis_id,job_type,status)
            VALUES(?,?,?,?,'DATASET_APPLY','QUEUED')
            """)
        .params(id, change, project, analysis)
        .update();
    db.sql(
            """
            INSERT INTO outbox(event_id,job_id,message_type,payload,worker_queue)
            VALUES(?,?,'dataset.apply',CAST(? AS jsonb),'ingestion')
            """)
        .params(UUID.randomUUID(), id, json.writeValueAsString(command))
        .update();
    return id;
  }
}
