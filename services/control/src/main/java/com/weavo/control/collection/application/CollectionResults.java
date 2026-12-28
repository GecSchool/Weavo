package com.weavo.control.collection.application;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.control.collection.domain.CollectionCompletion;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class CollectionResults {
  private final FieldFailureEvidence evidence;
  private final JdbcClient db;
  private final ObjectMapper json;
  private final IngestionCommands ingestion;
  private final CollectionSummary summary;
  private final CollectionRetries retries;
  private final RevisionFinish revisions;
  private final String bucket;

  public CollectionResults(
      FieldFailureEvidence evidence,
      JdbcClient db,
      ObjectMapper json,
      IngestionCommands ingestion,
      CollectionSummary summary,
      CollectionRetries retries,
      RevisionFinish revisions,
      @Value("${weavo.aws.bucket:${WEAVO_S3_BUCKET:weavo-local-artifacts}}") String bucket) {
    this.evidence = evidence;
    this.db = db;
    this.json = json;
    this.ingestion = ingestion;
    this.summary = summary;
    this.retries = retries;
    this.revisions = revisions;
    this.bucket = bucket;
  }

  private record Work(
      UUID parent,
      UUID source,
      UUID attempt,
      boolean accepted,
      boolean current,
      JsonNode command) {}

  @Transactional
  public Outcome receive(JsonNode event) {
    if (!"collection.completed".equals(event.path("event_type").asString("")))
      return Outcome.UNHANDLED;
    var result = CollectionCompletion.parse(event, bucket);
    var work =
        db.sql(
                """
                SELECT j.parent_job_id,j.source_id,j.active_attempt_id,j.accepted_event_id IS NOT NULL,
                  j.status='RUNNING' AND j.lease_expires_at>clock_timestamp() AND j.run_deadline>clock_timestamp(),
                  (o.payload->'payload')::text
                FROM job j JOIN outbox o USING(job_id)
                WHERE j.job_id=? AND j.job_type='COLLECTION' AND o.message_type='collection.execute'
                  AND o.worker_queue IN ('priority','scheduled')
                FOR UPDATE OF j
                """)
            .param(result.job())
            .query((r, n) ->
                new Work(
                    r.getObject(1, UUID.class),
                    r.getObject(2, UUID.class),
                    r.getObject(3, UUID.class),
                    r.getBoolean(4),
                    r.getBoolean(5),
                    json.readTree(r.getString(6))))
            .optional()
            .orElse(null);
    if (work == null) return Outcome.STALE;
    if (work.accepted()) return Outcome.DUPLICATE;
    var request = work.command();
    String reason = request.path("execution_reason").asString("");
    if (!Set.of("INITIAL", "SCHEDULED", "MANUAL", "RECOVERY", "REVISION").contains(reason))
      return Outcome.UNHANDLED;
    if (!work.current()
        || !result.attempt().equals(work.attempt())
        || !result.source().equals(work.source())
        || !result.source().toString().equals(request.path("source_id").asString(""))
        || result.navigation() != request.path("navigation_revision").asInt(-1))
      return Outcome.STALE;
    boolean initial = reason.equals("INITIAL");
    boolean revision = reason.equals("REVISION");
    UUID change = initial || revision ? work.parent() : null;
    if ((initial || revision) && change == null) return Outcome.STALE;
    var mode = initial ? appendMode(db, change, result.job(), result.results().keySet()) : "APPEND";
    if (revision) {
      if (!revisions.current(change, result.job(), request)) return Outcome.STALE;
      mode = "PREPARE";
    }
    if (mode == null) return Outcome.STALE;
    var targets = targets(result, request, change);
    if (targets == null) return Outcome.STALE;
    if (!accept(result)) return Outcome.STALE;
    for (var entry : targets.entrySet()) {
      UUID link = entry.getKey();
      JsonNode row = result.results().get(link);
      UUID child =
          row.get("can_ingest").booleanValue()
              ? ingestion.append(
                  result.job(), result.source(), change, mode, entry.getValue(), result.snapshot())
              : null;
      var error = row.path("error");
      if (error.isNull() && "FAILED".equals(row.path("status").asString("")))
        error = event.path("payload").path("error");
      evidence.register(result.job(), link, error);
      recordTarget(result, link, row, child, error);
    }
    if (change == null && targets.size() != result.results().size())
      db.sql(
              """
              UPDATE job_project_result SET status='CANCELLED',completed_at=clock_timestamp(),can_ingest=false
              WHERE job_id=? AND status='QUEUED'
              """)
          .param(result.job())
          .update();
    if (targets.size() == result.results().size()
        && retries.enqueue(result, request, event.get("payload").get("error")))
      return Outcome.ACCEPTED;
    if (revision) revisions.afterResult(change);
    else summary.afterResult(result.job());
    return Outcome.ACCEPTED;
  }

  private record Approval(boolean recheck, boolean prepared, boolean attachment) {}

  // 수집 결과와 적재 결과에서 같은 부모 변경, 승인 연결과 적재 모드를 확인한다.
  static String appendMode(JdbcClient db, UUID change, UUID collection, Set<UUID> links) {
    var approval =
        db.sql(
                """
                SELECT x.mode='RECHECK_SOURCE', EXISTS (SELECT 1 FROM job j JOIN outbox o USING(job_id)
                      WHERE j.parent_job_id=a.change_job_id AND j.job_type='SCHEMA_PREPARE'
                        AND j.status='SUCCEEDED' AND j.accepted_event_id IS NOT NULL
                        AND j.project_id=a.project_id AND j.analysis_id=a.analysis_id
                        AND j.ingestion_result->>'change_job_id'=a.change_job_id::text
                        AND j.ingestion_result->>'status'='SUCCEEDED'
                        AND j.ingestion_result->>'schema_version'='1'
                        AND o.message_type='schema.prepare'
                        AND o.payload->'payload'->>'change_job_id'=a.change_job_id::text
                        AND o.payload->'payload'->>'schema_version'='1'),x.mode='SOURCE_ATTACHMENT' AND coalesce((SELECT public_schema FROM revision_candidate_baseline WHERE analysis_id=x.analysis_id),true)
                FROM approved_change a
                JOIN project p ON p.project_id=a.project_id AND p.current_job_id=a.change_job_id
                JOIN analysis x ON x.analysis_id=a.analysis_id AND x.project_id=a.project_id
                JOIN job parent ON parent.job_id=a.change_job_id AND parent.project_id=a.project_id
                JOIN job c ON c.parent_job_id=parent.job_id AND c.project_id=a.project_id
                WHERE a.change_job_id=? AND a.end_confirmed_at IS NULL AND p.status='APPLYING'
                  AND p.current_analysis_id=a.analysis_id AND parent.analysis_id=a.analysis_id
                  AND parent.status='RUNNING' AND parent.job_type='CHANGE'
                  AND c.job_id=? AND c.job_type='COLLECTION' AND c.analysis_id=a.analysis_id
                FOR UPDATE OF p,a,parent
                """)
            .params(change, collection)
            .query((r, n) -> new Approval(r.getBoolean(1), r.getBoolean(2), r.getBoolean(3)))
            .optional()
            .orElse(null);
    if (approval == null) return null;
    if (approval.attachment()) {
      var valid =
          db.sql(
                  """
                  SELECT EXISTS(SELECT 1 FROM job b JOIN outbox o USING(job_id)
                  JOIN job c ON c.parent_job_id=b.parent_job_id JOIN outbox command ON command.job_id=c.job_id
                  WHERE b.parent_job_id=? AND c.job_id=? AND b.status='SUCCEEDED' AND b.accepted_event_id IS NOT NULL
                  AND b.ingestion_result->>'change_state'='OPEN' AND o.payload->'payload'->>'operation'='BEGIN_CHANGE'
                  AND o.payload->'payload'->>'change_type'='SOURCE_CHANGE'
                  AND NOT EXISTS (SELECT 1 FROM jsonb_array_elements(command.payload->'payload'->'projects') target
                     WHERE NOT (o.payload->'payload'->'add_project_source_ids' @> jsonb_build_array(target->>'project_source_id'))
                     OR target->'schema_version' <> o.payload->'payload'->'target_schema_version'))
                  """)
              .params(change, collection)
              .query(Boolean.class)
              .single();
      return valid ? "APPROVED_SOURCE_APPEND" : null;
    }
    if (approval.recheck()) {
      var open = RecheckChange.open(db, change).orElse(null);
      if (open == null || !links.equals(Set.of(open.link()))) return null;
      if (open.revision() != null) return "APPROVED_SOURCE_APPEND";
    }
    return approval.prepared() ? "APPEND" : null;
  }

  private record Mapping(UUID link, UUID project, int revision, String state, UUID current) {}

  private Map<UUID, JsonNode> targets(CollectionCompletion result, JsonNode command, UUID change) {
    var targets = new HashMap<UUID, JsonNode>();
    for (var t : command.path("projects")) {
      var link = UUID.fromString(t.get("project_source_id").stringValue());
      var row = result.results().get(link);
      if (targets.put(link, t) != null
          || row == null
          || !t.get("project_id").equals(row.get("project_id"))
          || !t.get("schema_version").equals(row.get("schema_version"))
          || !t.get("connector_revision").equals(row.get("connector_revision"))) return null;
    }
    if (!targets.keySet().equals(result.results().keySet())) return null;
    if (change == null)
      targets
          .entrySet()
          .removeIf(entry ->
              db.sql(
                      """
                      SELECT EXISTS(SELECT 1 FROM project_deletion WHERE project_id=?)
                      OR EXISTS(SELECT 1 FROM project_source WHERE project_source_id=? AND project_id=? AND status='DELETED')
                      """)
                  .params(
                      UUID.fromString(entry.getValue().path("project_id").stringValue()),
                      entry.getKey(),
                      UUID.fromString(entry.getValue().path("project_id").stringValue()))
                  .query(Boolean.class)
                  .single());
    if (targets.isEmpty()) return targets;
    var mappings =
        db.sql(
                """
                SELECT s.project_source_id,s.project_id,s.connector_revision,s.status,p.current_job_id
                FROM job_project_result r JOIN project_source s USING(project_source_id)
                JOIN shared_source src USING(source_id)
                JOIN project p ON p.project_id=s.project_id
                LEFT JOIN pending_connector pc ON pc.project_source_id=s.project_source_id AND pc.change_job_id=CAST(:change AS uuid)
                WHERE r.job_id=:job AND s.project_source_id IN (:targets) AND src.source_id=:source AND src.status='ACTIVE'
                  AND coalesce(pc.navigation_revision,src.navigation_revision)=:revision AND r.ingestion_job_id IS NULL
                ORDER BY s.project_source_id FOR UPDATE OF src,s,p,r
                """)
            .param("change", change)
            .param("job", result.job())
            .param("source", result.source())
            .param("revision", result.navigation())
            .param("targets", targets.keySet())
            .query((r, n) ->
                new Mapping(
                    r.getObject(1, UUID.class),
                    r.getObject(2, UUID.class),
                    r.getInt(3),
                    r.getString(4),
                    r.getObject(5, UUID.class)))
            .list();
    if (mappings.size() != targets.size()) return null;
    for (var m : mappings) {
      var t = targets.get(m.link());
      if ("REVISION".equals(command.path("execution_reason").asString(""))) {
        if (t == null
            || !"ACTIVE".equals(m.state())
            || !change.equals(m.current())
            || !m.project().toString().equals(t.path("project_id").asString(""))) return null;
        continue;
      }
      if (t == null
          || !m.project().toString().equals(t.path("project_id").asString(""))
          || m.revision() != t.path("connector_revision").asInt(-1)) return null;
      if (change == null) {
        if (!"ACTIVE".equals(m.state())) return null;
      } else if (!"APPLYING".equals(m.state())
          || !change.equals(m.current())
          || t.path("schema_version").asInt(-1) < 1) return null;
    }
    return targets;
  }

  // 시간 검사는 다른 작업의 잠금이 풀리기를 기다린 뒤에 한 번 더 수행한다.
  private boolean accept(CollectionCompletion result) {
    var ref =
        json.createObjectNode()
            .put("bucket", bucket)
            .put(
                "key",
                "collections/" + result.job() + "/attempts/" + result.attempt() + "/result.json");
    int accepted =
        db.sql(
                """
                UPDATE job SET status=?,completed_at=?,accepted_event_id=?,accepted_result_ref=CAST(? AS jsonb),
                  collection_stop_reason=?,lease_expires_at=NULL
                WHERE job_id=? AND status='RUNNING' AND accepted_event_id IS NULL
                  AND active_attempt_id=? AND lease_expires_at>clock_timestamp() AND run_deadline>clock_timestamp()
                  AND NOT EXISTS(SELECT 1 FROM received_event WHERE event_id=?)
                """)
            .params(
                result.status(),
                Timestamp.from(result.finished()),
                result.event(),
                ref.toString(),
                result.reason(),
                result.job(),
                result.attempt(),
                result.event())
            .update();
    if (accepted == 0) return false;
    db.sql("INSERT INTO received_event(event_id,job_id,attempt_id) VALUES(?,?,?)")
        .params(result.event(), result.job(), result.attempt())
        .update();
    if (!result.snapshot().isNull()
        && result.results().values().stream()
            .anyMatch(row -> row.path("can_ingest").booleanValue())) {
      // The source is locked with the target rows. Keep the old job until its consumers finish.
      db.sql(
              """
              INSERT INTO project_artifact_cleanup(cleanup_job_id,scope_id,kind,removed_links)
              SELECT ?, split_part(latest_snapshot_ref->>'key','/',2)::uuid,'RETIRE','[]'::jsonb
              FROM shared_source WHERE source_id=? AND latest_snapshot_ref->>'bucket'=?
                AND latest_snapshot_ref->>'key' ~ '^collections/[0-9a-f-]{36}/attempts/[0-9a-f-]{36}/(rewrites/[0-9a-f-]{36}/)?manifest[.]json$'
                AND split_part(latest_snapshot_ref->>'key','/',2)<>?
              ON CONFLICT DO NOTHING
              """)
          .params(result.job(), result.source(), bucket, result.job().toString())
          .update();
      db.sql("UPDATE shared_source SET latest_snapshot_ref=CAST(? AS jsonb) WHERE source_id=?")
          .params(result.snapshot().toString(), result.source())
          .update();
    }
    return true;
  }

  private void recordTarget(
      CollectionCompletion result, UUID link, JsonNode row, UUID child, JsonNode error) {
    var status = row.get("status").stringValue();
    db.sql(
            """
            UPDATE job_project_result SET status=?,started_at=?,completed_at=?,duration_ms=?,
              list_item_count=?,normal_extracted_record_count=?,null_skipped_record_count=?,
              error=CAST(? AS jsonb),can_ingest=?,ingestion_job_id=?
            WHERE job_id=? AND project_source_id=?
            """)
        .params(
            status,
            Timestamp.from(result.started()),
            Timestamp.from(result.finished()),
            Duration.between(result.started(), result.finished()).toMillis(),
            result.listCount(),
            count(row, "normal_extracted_record_count"),
            count(row, "null_skipped_record_count"),
            error.isNull() ? null : error.toString(),
            row.get("can_ingest").booleanValue(),
            child,
            result.job(),
            link)
        .update();
    db.sql(
            "UPDATE job_execution_link SET status=? WHERE collection_job_id=? AND project_source_id=?")
        .params(child == null ? status : "RUNNING", result.job(), link)
        .update();
  }

  private static Long count(JsonNode result, String key) {
    return result.hasNonNull(key) ? result.get(key).longValue() : null;
  }
}
