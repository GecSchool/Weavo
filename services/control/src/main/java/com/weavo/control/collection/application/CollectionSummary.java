package com.weavo.control.collection.application;

import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** 수집 워커의 실행 상태와 연결별 적재가 끝난 뒤의 상태를 구분한다. */
@Service
public class CollectionSummary {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final ManualExecution manual;
  private final SourceIssues issues;
  private final int window;

  public CollectionSummary(
      JdbcClient db,
      ObjectMapper json,
      ManualExecution manual,
      SourceIssues issues,
      @Value("${weavo.approval.start-window-seconds:600}") int window) {
    this.db = db;
    this.json = json;
    this.manual = manual;
    this.issues = issues;
    this.window = window;
  }

  private record Run(UUID change, UUID project, UUID analysis) {}

  private record Result(
      UUID project,
      UUID link,
      String status,
      String reason,
      String error,
      boolean needsAppend,
      String append,
      Integer normal,
      UUID failureJob,
      String failure) {
    boolean pending() {
      return needsAppend && (append == null || "QUEUED".equals(append) || "RUNNING".equals(append));
    }

    boolean unchanged() {
      return !needsAppend && "NO_CHANGE".equals(reason) && "SUCCEEDED".equals(status);
    }

    boolean written() {
      return "SUCCEEDED".equals(append) && normal != null && normal > 0;
    }

    boolean recovered() {
      if (error != null || !"SUCCEEDED".equals(status)) return false;
      if (needsAppend) return written();
      // 다른 연결이 계속 수집하면 변경이 없는 연결도 전체 종료 사유를 공유한다.
      return normal != null && normal > 0;
    }

    String problem() {
      if (error != null) return error;
      if (unchanged()) return null;
      if ("FAILED".equals(status)
          && ("TECHNICAL_FAILURE".equals(reason) || "ACCESS_BLOCKED".equals(reason))) return reason;
      if ("EMPTY_LIST".equals(reason)) return reason;
      if (normal != null && normal == 0) return "EMPTY_EXTRACTION";
      if (!"SUCCEEDED".equals(status)) return reason;
      if (needsAppend && !written()) return "INGESTION_FAILED";
      return null;
    }
  }

  public boolean finished(UUID collection) {
    return db.sql(
            """
            SELECT EXISTS(SELECT 1 FROM job j WHERE j.job_id=? AND j.job_type='COLLECTION'
              AND j.status IN ('SUCCEEDED','PARTIAL','FAILED','CANCELLED')
              AND NOT EXISTS (
                SELECT 1 FROM job_project_result r LEFT JOIN job i ON i.job_id=r.ingestion_job_id
                WHERE r.job_id=j.job_id AND r.can_ingest IS TRUE
                  AND (i.job_id IS NULL OR i.status IN ('QUEUED','RUNNING'))))
            """)
        .param(collection)
        .query(Boolean.class)
        .single();
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void afterResult(UUID collection) {
    var parent =
        db.sql(
                """
                SELECT c.change_job_id,c.project_id,c.analysis_id
                FROM job j JOIN approved_change c ON c.change_job_id=j.parent_job_id
                JOIN project p ON p.project_id=c.project_id AND p.current_job_id=c.change_job_id
                JOIN job parent ON parent.job_id=c.change_job_id
                JOIN outbox o ON o.job_id=j.job_id AND o.message_type='collection.execute'
                WHERE j.job_id=? AND c.end_confirmed_at IS NULL AND parent.status='RUNNING'
                  AND o.payload->'payload'->>'execution_reason'='INITIAL'
                FOR UPDATE OF c,parent
                """)
            .param(collection)
            .query((r, n) ->
                new Run(
                    r.getObject(1, UUID.class),
                    r.getObject(2, UUID.class),
                    r.getObject(3, UUID.class)))
            .optional();
    var rows = results(collection);
    for (var row : rows) {
      if (!row.pending()) reflect(collection, row, parent.isPresent());
    }
    manual.refresh(collection);
    if (parent.isPresent() && finished(collection)) closeIfSettled(parent.get());
    if (!rows.isEmpty() && rows.stream().noneMatch(Result::pending)) {
      finishRecovery(collection, rows.stream().allMatch(Result::recovered));
    }
  }

  // 동일 수집 작업을 잠근 상태에서 마지막 적재까지 끝난 뒤 한 번만 확정한다.
  void finishRecovery(UUID collection, boolean recovered) {
    var state =
        db.sql(
                """
                UPDATE source_repair d SET status=CASE
                  WHEN ? AND c.status='SUCCEEDED'
                    AND c.collection_stop_reason IN ('END_OF_LIST','TIME_LIMIT','NO_CHANGE')
                    AND NOT EXISTS (
                      SELECT 1 FROM job_project_result r LEFT JOIN source_issue i
                        ON i.project_source_id=r.project_source_id AND i.resolved_at IS NULL
                        AND i.evidence->>'collection_job_id'=r.job_id::text
                      WHERE r.job_id=c.job_id AND (r.list_item_count=0 OR i.issue_id IS NOT NULL))
                  THEN 'RESOLVED' ELSE 'NEEDS_REVIEW' END
                FROM job c WHERE c.job_id=? AND d.recovery_job_id=c.job_id AND d.status='COLLECTING'
                RETURNING d.status
                """)
            .params(recovered, collection)
            .query(String.class)
            .optional();
    if (state.filter("RESOLVED"::equals).isEmpty()) return;
    // 공유 이동 실패는 연결별로 열린다. 같은 코드로 재발해 근거가 교체된 문제는 남긴다.
    db.sql(
            """
            UPDATE source_issue i SET resolved_at=clock_timestamp()
            FROM source_repair d JOIN source_issue original ON original.issue_id=d.issue_id
            JOIN job_project_result r ON r.job_id=d.recovery_job_id
            WHERE d.recovery_job_id=? AND i.project_source_id=r.project_source_id
              AND i.resolved_at IS NULL AND i.code=original.code
              AND i.evidence->>'collection_job_id'=d.collection_job_id::text
              AND i.evidence->>'source_job_id'=d.source_job_id::text
              AND ((d.project_source_id IS NULL AND i.evidence->>'scope'='SOURCE')
                OR (d.project_source_id=i.project_source_id AND i.issue_id=d.issue_id
                    AND i.evidence->>'scope'='PROJECT_SOURCE'))
            """)
        .param(collection)
        .update();
  }

  // 복구를 더 진행할 수 없는 최초 수집도 다른 연결의 적재가 끝난 뒤 종료한다.
  void stopRepair(UUID change, UUID link, UUID collection) {
    var run =
        db.sql(
                """
                SELECT c.project_id,c.analysis_id FROM approved_change c
                JOIN project p ON p.project_id=c.project_id AND p.current_job_id=c.change_job_id
                WHERE c.change_job_id=? AND c.end_confirmed_at IS NULL AND p.status='APPLYING'
                FOR UPDATE OF c,p
                """)
            .param(change)
            .query(
                (r, n) -> new Run(change, r.getObject(1, UUID.class), r.getObject(2, UUID.class)))
            .optional()
            .orElse(null);
    if (run == null) return;
    int updated =
        db.sql(
                """
                UPDATE job_execution_link SET status='FAILED'
                WHERE request_job_id=? AND collection_job_id=? AND project_source_id=? AND status='NEEDS_REVIEW'
                """)
            .params(change, collection, link)
            .update();
    if (updated == 0) return;
    db.sql(
            "UPDATE project_source SET status='NEEDS_REVIEW' WHERE project_source_id=? AND status='APPLYING'")
        .param(link)
        .update();
    closeIfSettled(run);
  }

  private List<Result> results(UUID collection) {
    return db.sql(
            """
            SELECT s.project_id,r.project_source_id,r.status,c.collection_stop_reason,
                   coalesce(i.error->>'code',r.error->>'code'), r.can_ingest,child.status,
                   CASE WHEN r.can_ingest THEN i.normal_extracted_record_count
                        ELSE r.normal_extracted_record_count END,
                   CASE WHEN i.error->>'code' IS NOT NULL THEN i.job_id ELSE c.job_id END,
                   CASE WHEN i.error->>'code' IS NOT NULL THEN i.error::text ELSE r.error::text END
            FROM job_project_result r JOIN job c ON c.job_id=r.job_id
            JOIN project_source s ON s.project_source_id=r.project_source_id
            LEFT JOIN job child ON child.job_id=r.ingestion_job_id
            LEFT JOIN job_project_result i ON i.job_id=child.job_id AND i.project_source_id=r.project_source_id
            WHERE r.job_id=? ORDER BY r.project_source_id
            """)
        .param(collection)
        .query((r, n) ->
            new Result(
                r.getObject(1, UUID.class),
                r.getObject(2, UUID.class),
                r.getString(3),
                r.getString(4),
                r.getString(5),
                r.getBoolean(6),
                r.getString(7),
                r.getObject(8, Integer.class),
                r.getObject(9, UUID.class),
                r.getString(10)))
        .list();
  }

  private void reflect(UUID collection, Result result, boolean initial) {
    var problem = result.problem();
    boolean technical =
        !result.needsAppend()
            && "FAILED".equals(result.status())
            && ("TECHNICAL_FAILURE".equals(problem)
                || (problem != null && CollectionRetries.TRANSIENT.contains(problem)));
    boolean needsReview =
        technical
            || SourceIssues.needsReview(problem)
            || (initial
                && (problem == null || !RepairEvidence.supports(problem))
                && "FAILED".equals(result.append())
                && db.sql(
                        """
                        SELECT EXISTS(SELECT 1 FROM job c JOIN analysis a USING(analysis_id)
                          WHERE c.job_id=? AND a.mode IN ('RECHECK_SOURCE','SOURCE_ATTACHMENT'))
                        """)
                    .param(collection)
                    .query(Boolean.class)
                    .single());
    if (problem != null) {
      issues.open(collection, result.project(), result.link(), problem);
      if (result.failure() != null && RepairEvidence.supports(problem)) {
        issues.recordFailure(
            collection, result.failureJob(), result.link(), json.readTree(result.failure()), null);
      }
    }
    if (problem == null && (result.written() || result.unchanged()))
      issues.resolveTransientFailure(collection, result.link());
    issues.resolveEarlierZeros(collection, result.link(), result.written() || result.unchanged());
    if (initial) {
      if (!result.written() && problem != null && RepairEvidence.supports(problem)) {
        needsReview =
            needsReview
                || "EMPTY_LIST".equals(result.reason())
                || "TECHNICAL_FAILURE".equals(result.reason())
                || "ACCESS_BLOCKED".equals(result.reason())
                || "CANCELLED".equals(result.reason())
                || !db.sql(
                        """
                        SELECT EXISTS(SELECT 1 FROM source_issue WHERE project_source_id=? AND resolved_at IS NULL
                          AND evidence->>'collection_job_id'=? AND evidence->>'source_job_id' IS NOT NULL)
                        """)
                    .params(result.link(), collection.toString())
                    .query(Boolean.class)
                    .single();
      }
      String state = result.written() ? "ACTIVE" : needsReview ? "NEEDS_REVIEW" : "APPLYING";
      db.sql("UPDATE project_source SET status=? WHERE project_source_id=? AND status='APPLYING'")
          .params(state, result.link())
          .update();
    }
    // 공개 경합 뒤의 원본 APPEND 성공을 확인한 경우에만 다음 동기화를 ACTIVE로 돌린다.
    if (initial && result.needsAppend()) {
      db.sql(
              """
              UPDATE source_repair d SET status=CASE WHEN :published THEN 'VERIFIED' ELSE 'NEEDS_REVIEW' END,
                change_job_id=CASE WHEN :published THEN NULL ELSE d.change_job_id END,
                sync_job_id=CASE WHEN :published THEN NULL ELSE d.sync_job_id END
              FROM job_project_result r JOIN job j ON j.job_id=r.ingestion_job_id
              WHERE d.collection_job_id=r.job_id AND d.project_source_id=r.project_source_id
                AND r.job_id=:collection AND r.project_source_id=:link AND d.status='RECONCILING'
                AND j.accepted_event_id IS NOT NULL AND j.ingestion_result->>'change_job_id'=d.change_job_id::text
              """)
          .param("published", result.written())
          .param("collection", collection)
          .param("link", result.link())
          .update();
    }
    String status =
        problem == null || (initial && result.written())
            ? "SUCCEEDED"
            : needsReview ? "FAILED" : "NEEDS_REVIEW";
    db.sql(
            """
            UPDATE job_execution_link l SET status=? FROM job j
            WHERE l.collection_job_id=? AND l.project_source_id=?
              AND j.job_id=l.request_job_id AND j.job_type<>'MANUAL'
            """)
        .params(status, collection, result.link())
        .update();
  }

  // 변경 행 잠금 안에서 다른 출처가 끝났는지 확인한다. 복구 대기 중에는 변경을 닫지 않는다.
  private void closeIfSettled(Run run) {
    var statuses =
        db.sql(
                """
                SELECT l.status FROM job_execution_link l
                WHERE l.request_job_id=?
                """)
            .param(run.change())
            .query(String.class)
            .list();
    if (statuses.isEmpty()
        || statuses.stream().anyMatch(s -> !"SUCCEEDED".equals(s) && !"FAILED".equals(s))) return;
    if (db.sql(
            """
            SELECT EXISTS(SELECT 1 FROM job j JOIN outbox o ON o.job_id=j.job_id
              WHERE j.parent_job_id=? AND o.message_type='dataset.apply'
                AND o.payload->'payload'->>'operation'='END_CHANGE')
            """)
        .param(run.change())
        .query(Boolean.class)
        .single()) return;
    var id = UUID.randomUUID();
    var now = db.sql("SELECT clock_timestamp()").query(Timestamp.class).single().toInstant();
    var payload =
        json.createObjectNode()
            .put("project_id", run.project().toString())
            .put("change_job_id", run.change().toString())
            .put("operation", "END_CHANGE")
            .put("disposition", statuses.contains("FAILED") ? "ABANDONED" : "COMPLETED");
    var command =
        new CommandEnvelope<>(
            1,
            "dataset.apply",
            id.toString(),
            run.change().toString(),
            now.toString(),
            now.plusSeconds(window).toString(),
            payload);
    db.sql(
            """
            INSERT INTO job(job_id,parent_job_id,project_id,analysis_id,job_type,status)
            VALUES(?,?,?,?,'DATASET_APPLY','QUEUED')
            """)
        .params(id, run.change(), run.project(), run.analysis())
        .update();
    db.sql(
            """
            INSERT INTO outbox(event_id,job_id,message_type,payload,worker_queue)
            VALUES(?,?,'dataset.apply',CAST(? AS jsonb),'ingestion')
            """)
        .params(UUID.randomUUID(), id, json.writeValueAsString(command))
        .update();
  }
}
