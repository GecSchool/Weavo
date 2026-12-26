package com.weavo.control.collection.application;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 원래 승인과 재확인 결과에서 변경 대상 한 건을 찾는다. revision은 BEGIN 시점의 공개 데이터 리비전이다. */
record RecheckChange(UUID link, UUID issue, Long revision) {
  static boolean matches(JdbcClient db, UUID change, UUID beginJob) {
    return find(db, change, beginJob).isPresent();
  }

  static Optional<RecheckChange> open(JdbcClient db, UUID change) {
    return find(db, change, null);
  }

  // BEGIN 접수 때는 그 명령을 확인하고, 이후에는 같은 변경의 확정된 OPEN 결과까지 대조한다.
  private static Optional<RecheckChange> find(JdbcClient db, UUID change, UUID beginJob) {
    return db.sql(
            """
            SELECT s.project_source_id,q.issue_id,(b.ingestion_result->>'dataset_revision')::bigint
            FROM approved_change a
            JOIN analysis x ON x.analysis_id=a.analysis_id AND x.project_id=a.project_id
            JOIN job r ON r.analysis_id=x.analysis_id AND r.project_id=a.project_id
            JOIN source_recheck q ON q.job_id=r.job_id AND q.source_id=r.source_id
            JOIN approved_change previous ON previous.change_job_id=q.change_job_id
                AND previous.project_id=a.project_id AND previous.end_confirmed_at IS NOT NULL
            JOIN source_issue i ON i.issue_id=q.issue_id AND i.project_id=a.project_id
            JOIN job_project_result t ON t.job_id=r.job_id AND t.project_source_id=i.project_source_id
            JOIN project_source s ON s.project_source_id=t.project_source_id
                AND s.project_id=a.project_id AND s.source_id=q.source_id
            LEFT JOIN pending_connector pc ON pc.change_job_id=a.change_job_id AND pc.project_source_id=s.project_source_id
            JOIN job b ON b.parent_job_id=a.change_job_id AND b.job_type='DATASET_APPLY'
                AND b.analysis_id=x.analysis_id AND b.project_id=a.project_id
            JOIN outbox o ON o.job_id=b.job_id AND o.message_type='dataset.apply' AND o.worker_queue='ingestion'
            CROSS JOIN LATERAL (SELECT o.payload->'payload' AS cmd, b.ingestion_result AS reply) m
            WHERE a.change_job_id=:change AND x.mode='RECHECK_SOURCE'
              AND r.job_type='ANALYSIS' AND r.accepted_event_id IS NOT NULL
              AND o.payload->>'job_id'=b.job_id::text AND o.payload->>'parent_job_id'=a.change_job_id::text
              AND cmd->>'operation'='BEGIN_CHANGE' AND cmd->>'project_id'=a.project_id::text
              AND cmd->>'change_job_id'=a.change_job_id::text AND cmd->'target_schema_version'='1'::jsonb
              AND cmd->'target_project_source_ids'=jsonb_build_array(s.project_source_id)
              AND cmd->'delete_project_source_ids'='[]'::jsonb
              AND EXISTS (SELECT 1 FROM jsonb_array_elements(a.candidate_settings->'source_configs') cfg
                  WHERE cfg->>'project_source_id'=s.project_source_id::text
                    AND coalesce(pc.connector_revision::text,cfg->>'connector_revision')=s.connector_revision::text
                    AND cmd->'target_connector_revisions'=jsonb_build_array(jsonb_build_object(
                      'project_source_id',s.project_source_id,'schema_version',1,'connector_revision',cfg->'connector_revision')))
              AND ((cmd->>'change_type'='INITIAL' AND cmd->'expected_schema_version'='null'::jsonb
                    AND cmd->'add_project_source_ids'='[]'::jsonb
                    AND (:starting OR reply->'dataset_revision'='null'::jsonb))
                OR (cmd->>'change_type'='SOURCE_CHANGE' AND cmd->'expected_schema_version'='1'::jsonb
                    AND cmd->'add_project_source_ids'=cmd->'target_project_source_ids'
                    AND (:starting OR (reply->>'dataset_revision')::bigint>0)))
              AND ((:starting AND b.job_id=:beginJob) OR
                   (NOT :starting AND b.status='SUCCEEDED' AND b.accepted_event_id IS NOT NULL
                    AND reply->>'operation'='BEGIN_CHANGE' AND reply->>'project_id'=a.project_id::text
                    AND reply->>'change_job_id'=a.change_job_id::text
                    AND reply->>'status'='SUCCEEDED' AND reply->>'change_state'='OPEN'))
            """)
        .param("change", change)
        .param("starting", beginJob != null)
        .param("beginJob", beginJob)
        .query((r, n) ->
            new RecheckChange(
                r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getObject(3, Long.class)))
        .optional();
  }
}
