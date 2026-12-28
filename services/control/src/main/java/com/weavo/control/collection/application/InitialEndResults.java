package com.weavo.control.collection.application;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.worker.infrastructure.messaging.MessageValidation;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** 최초 변경의 종료 통지와 각 연결에서 확인한 적재 결과가 일치해야 다음 승인을 허용한다. */
@Service
public class InitialEndResults {
  private final JdbcClient db;
  private final RecheckRequests rechecks;
  private final SourceRemovalResults removals;
  private final SchemaMetadataResults metadata;
  private final PreparedCollectionResume resume;

  public InitialEndResults(
      JdbcClient db,
      RecheckRequests rechecks,
      SourceRemovalResults removals,
      SchemaMetadataResults metadata,
      PreparedCollectionResume resume) {
    this.db = db;
    this.rechecks = rechecks;
    this.removals = removals;
    this.metadata = metadata;
    this.resume = resume;
  }

  private record Change(
      UUID project,
      UUID parent,
      String disposition,
      boolean current,
      boolean accepted,
      boolean recheck,
      boolean prepared,
      boolean attachment,
      boolean publishedAttachment) {}

  private record Target(
      UUID link, UUID ingestion, boolean committed, boolean settled, long revision) {}

  @Transactional
  public Outcome receive(JsonNode event) {
    var result = event.path("payload");
    if ("UPDATE_SCHEMA_METADATA".equals(result.path("operation").asText("")))
      return metadata.receive(event);
    if (!"dataset.applied".equals(event.path("event_type").asString(""))
        || !"END_CHANGE".equals(result.path("operation").asString("")))
      return removals.receive(event);
    MessageValidation.eventType(event);
    var job = UUID.fromString(event.get("job_id").stringValue());
    var eventId = UUID.fromString(event.get("event_id").stringValue());
    var change = lock(job);
    if (change == null) return Outcome.UNHANDLED;
    if (change.accepted()) return Outcome.DUPLICATE;
    if (!change.current()
        || !change.project().toString().equals(result.path("project_id").asString(""))
        || !change.parent().toString().equals(result.path("change_job_id").asString("")))
      return Outcome.STALE;

    // 공개된 v1에 실패한 출처만 추가할 때는 별도 schema.prepare가 없다.
    var recheck = change.recheck() ? RecheckChange.open(db, change.parent()).orElse(null) : null;
    if (change.recheck() && (recheck == null || (recheck.revision() == null && !change.prepared())))
      return Outcome.STALE;
    String status = result.path("status").asString("");
    List<Target> targets = List.of();
    if ("SUCCEEDED".equals(status)) {
      targets = targets(change, recheck);
      // 대조가 끝나지 않으면 END 작업은 QUEUED로 남아 같은 명령으로 결과를 다시 요청한다.
      if (!matches(change, recheck, targets, result, removals.committed(change.parent())))
        return Outcome.STALE;
    } else if ("FAILED".equals(status)) {
      MessageValidation.messageError(result.path("error"), "$.payload.error", false);
    } else {
      return Outcome.STALE;
    }

    if (db.sql("INSERT INTO received_event(event_id,job_id) VALUES (?,?) ON CONFLICT DO NOTHING")
            .params(eventId, job)
            .update()
        == 0) return Outcome.DUPLICATE;
    db.sql(
            """
            UPDATE job SET status=?,completed_at=clock_timestamp(),accepted_event_id=?,
              ingestion_result=CAST(? AS jsonb) WHERE job_id=?
            """)
        .params(status, eventId, result.toString(), job)
        .update();
    if ("SUCCEEDED".equals(status)) finish(change, recheck, targets);
    return Outcome.ACCEPTED;
  }

  private Change lock(UUID job) {
    return db.sql(
            """
            SELECT a.project_id,a.change_job_id,o.payload->'payload'->>'disposition',
                   p.current_job_id=a.change_job_id AND p.status='APPLYING'
                     AND a.end_confirmed_at IS NULL AND parent.status='RUNNING'
                     AND child.status='QUEUED'
                     AND (x.mode='INITIAL' OR p.current_analysis_id=x.analysis_id),
                   child.accepted_event_id IS NOT NULL, x.mode='RECHECK_SOURCE',
                   EXISTS (
                     SELECT 1 FROM job j JOIN outbox prepared USING(job_id)
                     WHERE j.parent_job_id=parent.job_id AND j.job_type='SCHEMA_PREPARE'
                       AND j.project_id=a.project_id AND j.analysis_id=a.analysis_id
                       AND j.status='SUCCEEDED' AND j.accepted_event_id IS NOT NULL
                       AND j.ingestion_result->>'change_job_id'=a.change_job_id::text
                       AND j.ingestion_result->>'status'='SUCCEEDED'
                       AND j.ingestion_result->'schema_version'='1'::jsonb
                       AND prepared.message_type='schema.prepare' AND prepared.worker_queue='ingestion'
                       AND prepared.payload->'payload'->>'change_job_id'=a.change_job_id::text
                       AND prepared.payload->'payload'->'schema_version'='1'::jsonb), x.mode='SOURCE_ATTACHMENT',
                   x.mode='SOURCE_ATTACHMENT' AND coalesce((SELECT public_schema FROM revision_candidate_baseline WHERE analysis_id=x.analysis_id),true)
            FROM job child JOIN job parent ON parent.job_id=child.parent_job_id
            JOIN approved_change a ON a.change_job_id=parent.job_id
            JOIN analysis x ON x.analysis_id=a.analysis_id AND x.project_id=a.project_id
            JOIN project p ON p.project_id=a.project_id
            JOIN outbox o ON o.job_id=child.job_id
            WHERE child.job_id=? AND child.job_type='DATASET_APPLY' AND parent.job_type='CHANGE'
              AND child.project_id=a.project_id AND parent.project_id=a.project_id
              AND child.analysis_id=a.analysis_id AND parent.analysis_id=a.analysis_id
              AND x.mode IN ('INITIAL','RECHECK_SOURCE','SOURCE_ATTACHMENT')
              AND o.worker_queue='ingestion' AND o.message_type='dataset.apply'
              AND o.payload->'payload'->>'operation'='END_CHANGE'
              AND o.payload->'payload'->>'project_id'=a.project_id::text
              AND o.payload->'payload'->>'change_job_id'=a.change_job_id::text
              AND o.payload->'payload'->>'disposition' IN ('COMPLETED','ABANDONED')
            FOR UPDATE OF p,a,parent,child,o
            """)
        .param(job)
        .query((r, n) ->
            new Change(
                r.getObject(1, UUID.class),
                r.getObject(2, UUID.class),
                r.getString(3),
                r.getBoolean(4),
                r.getBoolean(5),
                r.getBoolean(6),
                r.getBoolean(7),
                r.getBoolean(8),
                r.getBoolean(9)))
        .optional()
        .filter(c -> c.prepared() || c.recheck() || c.attachment())
        .orElse(null);
  }

  private List<Target> targets(Change change, RecheckChange recheck) {
    String mode =
        change.publishedAttachment() || (recheck != null && recheck.revision() != null)
            ? "APPROVED_SOURCE_APPEND"
            : "APPEND";
    return db.sql(
            """
            SELECT l.project_source_id,r.ingestion_job_id,i.status='SUCCEEDED',
                   s.project_id=? AND c.parent_job_id=l.request_job_id AND c.job_type='COLLECTION'
                     AND (NOT ? OR (c.accepted_event_id IS NOT NULL AND c.source_id=s.source_id))
                     AND l.status IN ('SUCCEEDED','FAILED')
                     AND (r.ingestion_job_id IS NULL OR
                       (i.job_type='INGESTION' AND i.project_id=s.project_id
                        AND i.parent_job_id=l.collection_job_id AND i.accepted_event_id IS NOT NULL
                        AND i.ingestion_result->>'mode'=?
                        AND i.ingestion_result->>'project_id'=s.project_id::text
                        AND i.ingestion_result->>'project_source_id'=l.project_source_id::text
                        AND i.ingestion_result->>'change_job_id'=l.request_job_id::text
                        AND i.ingestion_result->>'status'=i.status
                        AND (i.status='FAILED' OR
                          (i.status='SUCCEEDED' AND i.ingestion_result->'error'='null'::jsonb
                           AND (i.ingestion_result->>'normal_extracted_record_count')::bigint>0)))),
                   (i.ingestion_result->>'dataset_revision')::bigint
            FROM job_execution_link l
            JOIN job c ON c.job_id=l.collection_job_id
            JOIN job_project_result r ON r.job_id=c.job_id AND r.project_source_id=l.project_source_id
            JOIN project_source s ON s.project_source_id=l.project_source_id
            LEFT JOIN job i ON i.job_id=r.ingestion_job_id
            WHERE l.request_job_id=?
            ORDER BY l.project_source_id FOR UPDATE OF l,r,s
            """)
        .params(change.project(), change.recheck(), mode, change.parent())
        .query((r, n) ->
            new Target(
                r.getObject(1, UUID.class),
                r.getObject(2, UUID.class),
                r.getBoolean(3),
                r.getBoolean(4),
                r.getLong(5)))
        .list();
  }

  private static boolean matches(
      Change change,
      RecheckChange recheck,
      List<Target> targets,
      JsonNode result,
      Map<UUID, UUID> deleted) {
    var appends = result.path("committed_appends");
    if ((targets.isEmpty() && !change.attachment())
        || !result.path("error").isNull()
        || !"CLOSED".equals(result.path("change_state").asString(""))
        || !change.disposition().equals(result.path("disposition").asString(""))
        || !appends.isArray()
        || !result.path("committed_deletions").isArray()
        || !matchesDeletions(result.path("committed_deletions"), deleted)
        || !result.path("replace_committed").isBoolean()
        || result.get("replace_committed").booleanValue()) return false;
    if (recheck != null
        && (targets.size() != 1 || !recheck.link().equals(targets.getFirst().link()))) return false;
    // 이미 공개된 프로젝트는 추가 출처의 적재가 없어도 기존 공개 리비전을 반환한다.
    Long published =
        change.publishedAttachment()
            ? Long.valueOf(1L)
            : recheck == null ? null : recheck.revision();
    var revision = result.path("dataset_revision");
    if (appends.isEmpty() && published == null) {
      if (!revision.isNull()) return false;
    } else if (!revision.isIntegralNumber()
        || !revision.canConvertToLong()
        || revision.longValue() < (published == null ? 1 : published)) return false;
    var seen = new HashSet<UUID>();
    var expected = new HashMap<String, String>();
    for (var target : targets) {
      if (!target.settled() || !seen.add(target.link())) return false;
      if (!target.committed()) continue;
      if (revision.isNull() || target.revision() < 1 || target.revision() > revision.longValue())
        return false;
      expected.put(target.link().toString(), target.ingestion().toString());
    }
    for (var item : appends) {
      if (!expected.remove(
          item.path("project_source_id").asString(""), item.path("job_id").asString("")))
        return false;
    }
    return expected.isEmpty();
  }

  private static boolean matchesDeletions(JsonNode results, Map<UUID, UUID> expected) {
    if (results.size() != expected.size()) return false;
    var unique = new HashSet<UUID>();
    for (var row : results) {
      var id = UUID.fromString(row.path("project_source_id").asText(""));
      if (!unique.add(id)
          || !Objects.equals(expected.get(id), UUID.fromString(row.path("job_id").asText(""))))
        return false;
    }
    return true;
  }

  private void finish(Change change, RecheckChange recheck, List<Target> targets) {
    // ABANDONED여도 이미 커밋된 연결은 공개 상태를 유지한다.
    int committed = 0;
    for (var target : targets) {
      if (target.committed()) committed++;
      db.sql("UPDATE project_source SET status=? WHERE project_id=? AND project_source_id=?")
          .params(target.committed() ? "ACTIVE" : "NEEDS_REVIEW", change.project(), target.link())
          .update();
    }
    String status =
        "COMPLETED".equals(change.disposition()) && committed == targets.size()
            ? "SUCCEEDED"
            : committed == 0 ? "FAILED" : "PARTIAL";
    db.sql("UPDATE job SET status=?,completed_at=clock_timestamp() WHERE job_id=?")
        .params(status, change.parent())
        .update();
    if (recheck != null && committed == 1) {
      db.sql(
              """
              UPDATE source_issue SET resolved_at=clock_timestamp()
              WHERE issue_id=? AND project_id=? AND project_source_id=? AND resolved_at IS NULL
              """)
          .params(recheck.issue(), change.project(), recheck.link())
          .update();
    }
    boolean visible =
        change.publishedAttachment()
            || committed > 0
            || (recheck != null && recheck.revision() != null);
    db.sql("UPDATE project SET status=?,current_job_id=NULL WHERE project_id=?")
        .params(visible ? "ACTIVE" : "NEEDS_REVIEW", change.project())
        .update();
    db.sql("UPDATE approved_change SET end_confirmed_at=clock_timestamp() WHERE change_job_id=?")
        .param(change.parent())
        .update();
    if (change.attachment()
        && !change.publishedAttachment()
        && !removals.committed(change.parent()).isEmpty())
      resume.begin(change.project(), change.parent());
    rechecks.resume(change.project());
  }
}
