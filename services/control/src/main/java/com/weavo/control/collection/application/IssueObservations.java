package com.weavo.control.collection.application;

import static com.weavo.worker.infrastructure.messaging.MessageValidation.*;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 중간 관찰은 해당 회차의 문제만 기록한다. 작업 종료와 후속 발행은 완료 이벤트가 맡는다. */
@Service
public class IssueObservations {
  private static final String PATH = "$.payload";
  private final JdbcClient db;
  private final SourceIssues issues;

  public IssueObservations(JdbcClient db, SourceIssues issues) {
    this.db = db;
    this.issues = issues;
  }

  private record Participant(UUID project, UUID link) {}

  @Transactional
  public Outcome receive(JsonNode event) {
    if (!"job.issue.detected".equals(event.path("event_type").asString("")))
      return Outcome.UNHANDLED;
    eventType(event);
    var payload = event.get("payload");
    var eventId = UUID.fromString(event.get("event_id").stringValue());
    var job = UUID.fromString(event.get("job_id").stringValue());
    boolean crawler =
        "CRAWLER"
            .equals(
                choice(
                    payload.get("reporting_service"),
                    PATH + ".reporting_service",
                    Set.of("CRAWLER", "INGESTION")));
    boolean shared =
        "SOURCE"
            .equals(
                choice(payload.get("scope"), PATH + ".scope", Set.of("SOURCE", "PROJECT_SOURCE")));
    messageError(payload.get("error"), PATH + ".error", false);
    String code = payload.get("error").get("code").stringValue();
    if (!validScope(payload, crawler, shared, code)) return Outcome.STALE;
    if (db.sql("SELECT EXISTS(SELECT 1 FROM received_event WHERE event_id=?)")
        .param(eventId)
        .query(Boolean.class)
        .single()) return Outcome.DUPLICATE;

    var attempt = crawler ? UUID.fromString(payload.get("attempt_id").stringValue()) : null;
    var collection = crawler ? job : appendCollection(job, payload);
    if (collection == null) return Outcome.STALE;
    var participants = participants(collection, payload, shared, crawler);
    if (participants.isEmpty() || (!shared && participants.size() != 1)) return Outcome.STALE;
    // 다른 트랜잭션의 잠금을 기다리는 동안 임대가 만료된 경우도 제외한다.
    if (crawler && !live(collection, attempt)) return Outcome.STALE;
    if (db.sql(
                "INSERT INTO received_event(event_id,job_id,attempt_id) VALUES(?,?,?) ON CONFLICT DO NOTHING")
            .params(eventId, job, attempt)
            .update()
        == 0) return Outcome.DUPLICATE;
    for (var participant : participants) {
      issues.open(collection, participant.project(), participant.link(), code);
      issues.recordFailure(collection, job, participant.link(), payload.get("error"), payload);
    }
    // 부분 적재의 필드 오류 통지는 성공 응답보다 늦게 도착할 수 있다.
    if (!crawler) {
      db.sql(
              "UPDATE source_repair SET status='NEEDS_REVIEW' WHERE recovery_job_id=? AND status='RESOLVED'")
          .param(collection)
          .update();
    }
    return Outcome.ACCEPTED;
  }

  private static boolean validScope(JsonNode p, boolean crawler, boolean shared, String code) {
    if (crawler) {
      uuid(p.get("attempt_id"), PATH + ".attempt_id", false);
      positiveInt(p.get("navigation_revision"), PATH + ".navigation_revision");
    } else if (p.has("attempt_id") || shared) return false;
    uuid(p.get("source_id"), PATH + ".source_id", false);
    var fields = array(p.get("field_ids"), PATH + ".field_ids");
    var unique = new HashSet<String>();
    for (var field : fields) {
      uuid(field, PATH + ".field_ids", false);
      if (!unique.add(field.stringValue())) return false;
    }
    if (shared) {
      return !"EMPTY_EXTRACTION".equals(code)
          && !RepairEvidence.fieldFailure(code)
          && fields.isEmpty()
          && p.path("project_id").isNull()
          && p.path("project_source_id").isNull()
          && p.path("connector_revision").isNull()
          && p.path("schema_version").isNull();
    }
    if ("EMPTY_LIST".equals(code)) return false;
    uuid(p.get("project_id"), PATH + ".project_id", false);
    uuid(p.get("project_source_id"), PATH + ".project_source_id", false);
    positiveInt(p.get("schema_version"), PATH + ".schema_version");
    positiveInt(p.get("connector_revision"), PATH + ".connector_revision");
    return true;
  }

  // 최신 반복 적재의 부분 성공 통지와, 확정 실패에서 누락된 동일 오류의 필드를 받는다.
  private UUID appendCollection(UUID job, JsonNode payload) {
    String code = payload.path("error").path("code").stringValue();
    return db.sql(
            """
            SELECT c.job_id FROM job j JOIN job c ON c.job_id=j.parent_job_id AND c.source_id=j.source_id
            JOIN job_project_result r ON r.job_id=j.job_id
            JOIN job_project_result cr ON cr.job_id=c.job_id AND cr.project_source_id=r.project_source_id
            JOIN outbox o ON o.job_id=j.job_id AND o.worker_queue='ingestion'
            WHERE j.job_id=? AND j.job_type='INGESTION'
              AND ((j.status IN ('QUEUED','RUNNING') AND r.status IN ('QUEUED','RUNNING')
                    AND j.accepted_event_id IS NULL)
                OR (? AND j.accepted_event_id IS NOT NULL
                    AND ((j.status='SUCCEEDED' AND r.status='SUCCEEDED'
                          AND r.normal_extracted_record_count>0
                          AND j.ingestion_result->>'invalid_record_count' IS DISTINCT FROM '0')
                      OR (j.status='FAILED' AND r.status='FAILED' AND r.error->>'code'=?
                          AND EXISTS (
                            SELECT 1 FROM source_issue i WHERE i.project_id=j.project_id
                              AND i.project_source_id=r.project_source_id AND i.resolved_at IS NULL
                              AND i.code=r.error->>'code'
                              AND i.evidence->>'collection_job_id'=c.job_id::text
                              AND i.evidence->>'source_job_id'=j.job_id::text)))
                    AND o.payload->'payload'->'change_job_id'='null'::jsonb
                    AND NOT EXISTS (
                       SELECT 1 FROM job newer JOIN job_project_result nr USING(job_id)
                       WHERE newer.job_type='COLLECTION' AND nr.project_source_id=r.project_source_id
                         AND newer.job_id<>c.job_id AND newer.created_at>=c.created_at)))
              AND c.job_type='COLLECTION' AND c.accepted_event_id IS NOT NULL
              AND cr.ingestion_job_id=j.job_id AND cr.can_ingest AND o.message_type='ingestion.execute'
              AND o.payload->>'job_id'=j.job_id::text AND o.payload->>'parent_job_id'=c.job_id::text
              AND o.payload->'payload'->>'mode'='APPEND'
              AND o.payload->'payload'->>'project_id'=j.project_id::text
              AND o.payload->'payload'->>'project_source_id'=r.project_source_id::text
              AND o.payload->'payload'->>'source_id'=j.source_id::text
              AND o.payload->'payload'->>'change_job_id' IS NOT DISTINCT FROM c.parent_job_id::text
              AND j.project_id=? AND r.project_source_id=?
              AND (o.payload->'payload'->>'schema_version')::int=?
              AND (o.payload->'payload'->>'connector_revision')::int=?
            FOR UPDATE OF c,j,r,cr
            """)
        .params(
            job,
            RepairEvidence.fieldFailure(code),
            code,
            UUID.fromString(payload.get("project_id").stringValue()),
            UUID.fromString(payload.get("project_source_id").stringValue()),
            payload.get("schema_version").intValue(),
            payload.get("connector_revision").intValue())
        .query(UUID.class)
        .optional()
        .orElse(null);
  }

  private List<Participant> participants(
      UUID collection, JsonNode payload, boolean shared, boolean crawler) {
    var scope = ((ObjectNode) payload).deepCopy();
    scope.remove("error");
    return db.sql(
            """
            SELECT s.project_id,s.project_source_id
            FROM job c JOIN outbox o ON o.job_id=c.job_id AND o.message_type='collection.execute'
            JOIN job_project_result r ON r.job_id=c.job_id
            JOIN project_source s ON s.project_source_id=r.project_source_id AND s.source_id=c.source_id
            JOIN shared_source src ON src.source_id=c.source_id AND src.status='ACTIVE'
            JOIN project p ON p.project_id=s.project_id
            JOIN LATERAL jsonb_array_elements(o.payload->'payload'->'projects') t
              ON t->>'project_source_id'=s.project_source_id::text AND t->>'project_id'=s.project_id::text
            CROSS JOIN (SELECT CAST(? AS jsonb) AS issue) report
            WHERE c.job_id=? AND c.job_type='COLLECTION' AND o.worker_queue IN ('priority','scheduled')
              AND o.payload->>'job_id'=c.job_id::text
              AND o.payload->'payload'->>'source_id'=c.source_id::text
              AND issue->>'source_id'=c.source_id::text
              AND (o.payload->'payload'->>'navigation_revision')::int=src.navigation_revision
              AND (issue->>'navigation_revision' IS NULL OR
                   issue->'navigation_revision'=o.payload->'payload'->'navigation_revision')
              AND (t->>'connector_revision')::int=s.connector_revision
              AND (NOT ? OR (c.status='RUNNING' AND c.accepted_event_id IS NULL
                AND c.active_attempt_id::text=issue->>'attempt_id' AND r.ingestion_job_id IS NULL))
              AND (? OR (issue->'project_id'=t->'project_id'
                AND issue->'project_source_id'=t->'project_source_id'
                AND issue->'schema_version'=t->'schema_version'
                AND issue->'connector_revision'=t->'connector_revision'
                AND NOT EXISTS (SELECT 1 FROM jsonb_array_elements_text(issue->'field_ids') f(id)
                  WHERE NOT EXISTS (SELECT 1 FROM jsonb_array_elements(t->'schema'->'fields') field
                    WHERE field->>'field_id'=f.id))))
              AND ((o.payload->'payload'->>'execution_reason' IN ('MANUAL','SCHEDULED','RECOVERY')
                  AND s.status='ACTIVE' AND p.status NOT IN ('DELETING','DELETE_FAILED'))
                OR (o.payload->'payload'->>'execution_reason'='INITIAL' AND s.status='APPLYING'
                  AND t->'schema_version'='1'::jsonb AND p.status='APPLYING'
                  AND p.current_job_id=c.parent_job_id AND EXISTS (
                    SELECT 1 FROM approved_change a JOIN job parent ON parent.job_id=a.change_job_id
                    WHERE a.change_job_id=c.parent_job_id AND a.end_confirmed_at IS NULL
                      AND a.project_id=p.project_id AND a.analysis_id=p.current_analysis_id
                      AND parent.job_type='CHANGE' AND parent.status='RUNNING')))
            ORDER BY s.project_source_id FOR UPDATE OF c,src,s,p,r
            """)
        .params(scope.toString(), collection, crawler, shared)
        .query((r, n) -> new Participant(r.getObject(1, UUID.class), r.getObject(2, UUID.class)))
        .list();
  }

  private boolean live(UUID collection, UUID attempt) {
    return db.sql(
            """
            SELECT EXISTS(SELECT 1 FROM job WHERE job_id=? AND active_attempt_id=?
              AND status='RUNNING' AND lease_expires_at>clock_timestamp() AND run_deadline>clock_timestamp())
            """)
        .params(collection, attempt)
        .query(Boolean.class)
        .single();
  }
}
