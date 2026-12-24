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
    var sources =
        db.sql(
                """
                SELECT source_id FROM source_repair WHERE status IN ('VERIFIED','SYNCED')
                UNION
                SELECT s.source_id FROM source_issue i JOIN project_source s USING(project_source_id,project_id)
                WHERE i.resolved_at IS NULL AND s.status='ACTIVE' AND s.source_id IS NOT NULL
                  AND i.code IN ('NAVIGATION_FAILED','FIELD_EXTRACTION_FAILED','TYPE_CONVERSION_FAILED','PARSER_FAILED')
                  AND i.evidence->>'source_job_id' IS NOT NULL
                  AND NOT EXISTS (SELECT 1 FROM source_repair d WHERE d.source_id=s.source_id
                    AND (d.status IN ('ANALYZING','VERIFIED','SYNCING','SYNCED','COLLECTING')
                      OR (d.collection_job_id::text=i.evidence->>'collection_job_id'
                        AND (d.project_source_id IS NULL OR d.project_source_id=s.project_source_id))))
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
