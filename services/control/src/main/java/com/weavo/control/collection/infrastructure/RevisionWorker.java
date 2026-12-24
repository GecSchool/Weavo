package com.weavo.control.collection.infrastructure;

import com.weavo.control.collection.application.RevisionSwitch;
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
public class RevisionWorker {
  private static final Logger LOG = LoggerFactory.getLogger(RevisionWorker.class);
  private final JdbcClient db;
  private final RevisionSwitch revisions;

  public RevisionWorker(JdbcClient db, RevisionSwitch revisions) {
    this.db = db;
    this.revisions = revisions;
  }

  @Scheduled(fixedDelayString = "${weavo.collection.revision-poll-ms:5000}")
  public void poll() {
    var changes =
        db.sql(
                "SELECT change_job_id FROM revision_preparation WHERE status='READY' ORDER BY change_job_id")
            .query(UUID.class)
            .list();
    for (var change : changes) {
      try {
        revisions.dispatch(change);
      } catch (RuntimeException failure) {
        LOG.warn("Deferring revision {} ({})", change, failure.getClass().getSimpleName());
      }
    }
  }
}
