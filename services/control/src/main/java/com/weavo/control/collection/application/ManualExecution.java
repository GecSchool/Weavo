package com.weavo.control.collection.application;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class ManualExecution {
  private final JdbcClient db;

  public ManualExecution(JdbcClient db) {
    this.db = db;
  }

  UUID queue(UUID project, List<UUID> links, UUID recheck) {
    var job = UUID.randomUUID();
    db.sql(
            """
            INSERT INTO job(job_id,project_id,parent_job_id,job_type,status,started_at)
            VALUES(?,?,?,'MANUAL','RUNNING',clock_timestamp())
            """)
        .params(job, project, recheck)
        .update();
    for (var link : links) {
      db.sql("INSERT INTO job_project_result(job_id,project_source_id,status) VALUES(?,?,'QUEUED')")
          .params(job, link)
          .update();
    }
    return job;
  }

  // 요청별 QUEUED 결과가 후속 예약이다. 기존 실행에 포함되지 않은 예약은 그대로 둔다.
  public UUID joinRunning(UUID source) {
    lock(source);
    var current = busyCollection(source);
    if (current != null) attach(source, current, false);
    return current;
  }

  void lock(UUID source) {
    db.sql("SELECT source_id FROM shared_source WHERE source_id=? FOR UPDATE")
        .param(source)
        .query(UUID.class)
        .optional();
  }

  UUID busyCollection(UUID source) {
    return db.sql(
            """
            SELECT c.job_id FROM job c WHERE c.job_type='COLLECTION' AND c.source_id=?
              AND (c.status IN ('QUEUED','RUNNING') OR EXISTS (
                  SELECT 1 FROM job i WHERE i.parent_job_id=c.job_id
                  AND i.job_type='INGESTION' AND i.status IN ('QUEUED','RUNNING')))
            ORDER BY c.created_at DESC,c.job_id DESC LIMIT 1
            """)
        .param(source)
        .query(UUID.class)
        .optional()
        .orElse(null);
  }

  void attach(UUID source, UUID collection) {
    attach(source, collection, true);
  }

  // 재확인 요청은 검증 전에 시작한 수집에 합류하지 않고 다음 신규 실행을 기다린다.
  private void attach(UUID source, UUID collection, boolean fresh) {
    var added =
        db.sql(
                """
                INSERT INTO job_execution_link(request_job_id,collection_job_id,project_source_id,status)
                SELECT m.job_id,c.job_id,r.project_source_id,'RUNNING'
                FROM job m JOIN job_project_result r USING(job_id)
                JOIN project_source s ON s.project_source_id=r.project_source_id AND s.project_id=m.project_id
                JOIN job_project_result c ON c.job_id=? AND c.project_source_id=s.project_source_id
                WHERE m.job_type='MANUAL' AND m.status='RUNNING' AND s.source_id=? AND r.status='QUEUED'
                  AND NOT EXISTS (SELECT 1 FROM outbox o WHERE o.job_id=c.job_id
                    AND o.payload->'payload'->>'execution_reason'='REVISION')
                  AND (? OR m.parent_job_id IS NULL)
                  AND NOT EXISTS (SELECT 1 FROM job_execution_link l WHERE l.request_job_id=m.job_id
                                     AND l.project_source_id=r.project_source_id)
                ON CONFLICT DO NOTHING
                """)
            .params(collection, source, fresh)
            .update();
    if (added > 0) refresh(collection);
  }

  public void refresh(UUID collection) {
    // 워커가 시작하기 전에 만료되면 실제 출처 결과는 QUEUED로 남아 있다.
    db.sql(
            """
            UPDATE job_project_result r SET status='FAILED',completed_at=c.completed_at,
              error='{"code":"TECHNICAL_FAILURE","message":"수집이 완료되지 않았습니다.","details":{}}'::jsonb
            FROM job c WHERE c.job_id=? AND c.job_id=r.job_id AND c.job_type='COLLECTION'
              AND c.status IN ('FAILED','CANCELLED') AND c.accepted_event_id IS NULL
              AND r.status IN ('QUEUED','RUNNING') AND r.ingestion_job_id IS NULL
            """)
        .param(collection)
        .update();
    // 서로 다른 출처의 결과가 동시에 들어와도 마지막 트랜잭션이 부모의 전체 결과를 다시 읽는다.
    var requests =
        db.sql(
                """
                SELECT j.job_id FROM job j WHERE j.job_type='MANUAL' AND j.status='RUNNING'
                  AND EXISTS(SELECT 1 FROM job_execution_link l
                             WHERE l.request_job_id=j.job_id AND l.collection_job_id=?)
                ORDER BY j.job_id FOR UPDATE
                """)
            .param(collection)
            .query(UUID.class)
            .list();
    for (UUID request : requests) {
      db.sql(
              """
              WITH outcomes AS (
                SELECT r.project_source_id,
                  CASE
                    WHEN c.status IN ('QUEUED','RUNNING') THEN 'RUNNING'
                    WHEN r.can_ingest AND (i.status IS NULL OR i.status IN ('QUEUED','RUNNING')) THEN 'RUNNING'
                    WHEN r.can_ingest AND i.status='SUCCEEDED' AND i.normal_extracted_record_count>0 THEN 'SUCCEEDED'
                    WHEN r.can_ingest IS NOT TRUE AND r.status='SUCCEEDED'
                      AND (c.collection_stop_reason='NO_CHANGE' OR
                           (c.collection_stop_reason IS DISTINCT FROM 'EMPTY_LIST'
                            AND r.normal_extracted_record_count IS DISTINCT FROM 0)) THEN 'SUCCEEDED'
                    ELSE 'FAILED' END AS outcome,
                  r.started_at,r.duration_ms,r.list_item_count,COALESCE(i.error,r.error) AS error,
                  CASE WHEN r.can_ingest THEN i.normal_extracted_record_count
                       ELSE r.normal_extracted_record_count END AS normal
                FROM job_execution_link l JOIN job c ON c.job_id=l.collection_job_id
                JOIN job_project_result r ON r.job_id=c.job_id AND r.project_source_id=l.project_source_id
                LEFT JOIN job_project_result i ON i.job_id=r.ingestion_job_id AND i.project_source_id=r.project_source_id
                WHERE l.request_job_id=? AND l.collection_job_id=?
              )
              UPDATE job_project_result m SET status=o.outcome,started_at=o.started_at,
                completed_at=CASE WHEN o.outcome<>'RUNNING' THEN clock_timestamp() END,
                duration_ms=o.duration_ms,list_item_count=o.list_item_count,
                normal_extracted_record_count=o.normal,error=o.error
              FROM outcomes o WHERE m.job_id=? AND m.project_source_id=o.project_source_id
                AND m.status IN ('QUEUED','RUNNING')
              """)
          .params(request, collection, request)
          .update();
      db.sql(
              """
              UPDATE job_execution_link l SET status=r.status FROM job_project_result r
              WHERE r.job_id=l.request_job_id AND r.project_source_id=l.project_source_id
                AND l.request_job_id=? AND l.collection_job_id=?
              """)
          .params(request, collection)
          .update();
      finish(request);
    }
  }

  public void discardInactive() {
    var requests =
        db.sql(
                """
                SELECT m.job_id FROM job m WHERE m.job_type='MANUAL' AND m.status='RUNNING'
                AND EXISTS (SELECT 1 FROM job_project_result r WHERE r.job_id=m.job_id
                  AND r.status='QUEUED' AND NOT EXISTS (
                    SELECT 1 FROM project_source s JOIN shared_source a USING(source_id)
                    JOIN project p ON p.project_id=s.project_id
                    WHERE s.project_source_id=r.project_source_id AND s.project_id=m.project_id
                      AND p.status NOT IN ('DELETING','DELETE_FAILED') AND s.status='ACTIVE' AND a.status='ACTIVE'))
                ORDER BY m.job_id FOR UPDATE SKIP LOCKED
                """)
            .query(UUID.class)
            .list();
    for (var request : requests) {
      db.sql(
              """
              UPDATE job_project_result r SET status='FAILED',completed_at=clock_timestamp(),
                  error='{"code":"NO_ACTIVE_SOURCES","message":"수집할 수 없는 출처입니다.","details":{}}'::jsonb
              WHERE r.job_id=? AND r.status='QUEUED' AND NOT EXISTS (
                SELECT 1 FROM project_source s JOIN shared_source a USING(source_id)
                JOIN project p ON p.project_id=s.project_id
                WHERE s.project_source_id=r.project_source_id AND p.status NOT IN ('DELETING','DELETE_FAILED')
                  AND s.status='ACTIVE' AND a.status='ACTIVE')
              """)
          .param(request)
          .update();
      finish(request);
    }
  }

  private void finish(UUID request) {
    db.sql(
            """
            UPDATE job j SET status=totals.outcome,completed_at=clock_timestamp()
            FROM (
              SELECT job_id,CASE WHEN bool_and(status='SUCCEEDED') THEN 'SUCCEEDED'
                            WHEN bool_and(status='FAILED') THEN 'FAILED' ELSE 'PARTIAL' END AS outcome
              FROM job_project_result WHERE job_id=? GROUP BY job_id
              HAVING bool_and(status IN ('SUCCEEDED','FAILED'))
            ) totals
            WHERE j.job_id=totals.job_id AND j.status='RUNNING' AND j.job_type='MANUAL'
            """)
        .param(request)
        .update();
  }
}
