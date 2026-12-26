package com.weavo.control.collection.infrastructure;

import com.weavo.control.collection.application.RepairActivation;
import com.weavo.control.collection.application.RepairRequests;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(
    name = "weavo.jobs.dispatch-enabled",
    havingValue = "true",
    matchIfMissing = true)
public class RepairWorker {
  private static final Logger LOG = LoggerFactory.getLogger(RepairWorker.class);
  private final JdbcClient db;
  private final RepairRequests requests;
  private final RepairActivation activation;

  public RepairWorker(JdbcClient db, RepairRequests requests, RepairActivation activation) {
    this.db = db;
    this.requests = requests;
    this.activation = activation;
  }

  @Scheduled(fixedDelayString = "${weavo.collection.repair-poll-ms:5000}")
  public void poll() {
    // 워커 임대 전 만료도 더 이상 다른 요청을 막지 않도록 마무리한다.
    db.sql(
            """
            UPDATE source_repair d SET status='NEEDS_REVIEW'
            FROM job j WHERE j.status IN ('FAILED','CANCELLED') AND j.accepted_event_id IS NULL
              AND ((d.status='ANALYZING' AND j.job_id=d.analysis_job_id)
                OR (d.status='COLLECTING' AND j.job_id=d.recovery_job_id))
            """)
        .update();
    db.sql(
            """
            UPDATE source_repair d SET status='STALE'
            FROM approved_change a JOIN project p USING(project_id)
            WHERE d.change_job_id=a.change_job_id AND d.status IN ('ANALYZING','VERIFIED','SYNCING','SYNCED','RECONCILING')
              AND (a.end_confirmed_at IS NOT NULL OR p.current_job_id IS DISTINCT FROM a.change_job_id)
            """)
        .update();
    var sources =
        db.sql(
                """
                SELECT source_id FROM source_repair WHERE status IN ('VERIFIED','SYNCED')
                UNION
                SELECT s.source_id FROM source_issue i JOIN project_source s USING(project_source_id,project_id)
                WHERE i.resolved_at IS NULL AND s.status IN ('ACTIVE','APPLYING') AND s.source_id IS NOT NULL
                  AND i.code IN ('NAVIGATION_FAILED','FIELD_EXTRACTION_FAILED','TYPE_CONVERSION_FAILED','PARSER_FAILED')
                  AND i.evidence->>'source_job_id' IS NOT NULL
                  AND NOT EXISTS (SELECT 1 FROM source_repair d WHERE d.source_id=s.source_id
                    AND (d.status IN ('ANALYZING','VERIFIED','SYNCING','SYNCED','COLLECTING')
                      OR (d.collection_job_id::text=i.evidence->>'collection_job_id'
                        AND (d.project_source_id IS NULL OR d.project_source_id=s.project_source_id))))
                UNION
                SELECT d.source_id FROM source_repair d JOIN job_execution_link l
                  ON l.request_job_id=d.change_job_id AND l.collection_job_id=d.collection_job_id
                  AND l.status='NEEDS_REVIEW'
                JOIN approved_change a ON a.change_job_id=d.change_job_id AND a.end_confirmed_at IS NULL
                JOIN project p ON p.project_id=a.project_id AND p.current_job_id=d.change_job_id
                WHERE d.status IN ('NEEDS_REVIEW','STALE','APPROVAL_REQUIRED','PROJECT_REVIEW')
                ORDER BY source_id
                """)
            .query(UUID.class)
            .list();
    for (var source : sources) {
      try {
        if (!activation.dispatch(source)) requests.dispatch(source);
      } catch (RuntimeException failure) {
        LOG.warn("Deferring repair for source {} ({})", source, failure.getClass().getSimpleName());
      }
    }
  }
}
