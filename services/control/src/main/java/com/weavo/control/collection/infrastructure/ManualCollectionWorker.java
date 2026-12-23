package com.weavo.control.collection.infrastructure;

import com.weavo.control.collection.application.ManualDispatch;
import com.weavo.control.collection.application.ManualExecution;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@ConditionalOnProperty(
    name = "weavo.jobs.dispatch-enabled",
    havingValue = "true",
    matchIfMissing = true)
public class ManualCollectionWorker {
  private static final Logger LOG = LoggerFactory.getLogger(ManualCollectionWorker.class);
  private final JdbcClient db;
  private final ManualDispatch dispatch;
  private final ManualExecution execution;
  private final TransactionTemplate tx;

  public ManualCollectionWorker(
      JdbcClient db, ManualDispatch dispatch, ManualExecution execution, TransactionTemplate tx) {
    this.db = db;
    this.dispatch = dispatch;
    this.execution = execution;
    this.tx = tx;
  }

  @Scheduled(fixedDelayString = "${weavo.collection.manual-poll-ms:5000}")
  public void poll() {
    tx.executeWithoutResult(t -> execution.discardInactive());
    // 작업 만료 또는 결과 커밋과 합류가 겹쳐 알림을 놓친 요청도 다시 집계한다.
    var terminal =
        db.sql(
                """
                SELECT DISTINCT c.job_id FROM job m JOIN job_execution_link l ON m.job_id=l.request_job_id
                JOIN job c ON c.job_id=l.collection_job_id
                JOIN job_project_result r ON r.job_id=c.job_id AND r.project_source_id=l.project_source_id
                LEFT JOIN job child ON child.job_id=r.ingestion_job_id
                WHERE m.job_type='MANUAL' AND m.status='RUNNING' AND l.status IN ('QUEUED','RUNNING')
                  AND c.status NOT IN ('QUEUED','RUNNING')
                  AND (r.can_ingest IS NOT TRUE OR child.status NOT IN ('QUEUED','RUNNING'))
                """)
            .query(UUID.class)
            .list();
    for (UUID job : terminal) tx.executeWithoutResult(t -> execution.refresh(job));

    var pending =
        db.sql(
                """
                SELECT DISTINCT s.source_id FROM job m JOIN job_project_result r USING(job_id)
                JOIN project_source s USING(project_source_id)
                WHERE m.job_type='MANUAL' AND m.status='RUNNING' AND r.status='QUEUED'
                  AND s.source_id IS NOT NULL
                UNION
                SELECT source_id FROM collection_schedule_slot
                WHERE NOT ignored AND collection_job_id IS NULL
                """)
            .query(UUID.class)
            .list();
    for (UUID source : pending) {
      try {
        dispatch.dispatch(source);
      } catch (RuntimeException failure) {
        LOG.warn(
            "Collection deferred for source {} ({})", source, failure.getClass().getSimpleName());
      }
    }
  }
}
