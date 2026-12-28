package com.weavo.control.collection.infrastructure;

import com.weavo.control.collection.application.FieldFailureEvidence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(
    name = "weavo.jobs.dispatch-enabled",
    havingValue = "true",
    matchIfMissing = true)
class FieldFailureWorker {
  private static final Logger LOG = LoggerFactory.getLogger(FieldFailureWorker.class);
  private final FieldFailureEvidence evidence;

  FieldFailureWorker(FieldFailureEvidence evidence) {
    this.evidence = evidence;
  }

  @Scheduled(fixedDelayString = "${weavo.s3.evidence-poll-ms:5000}")
  void poll() {
    try {
      evidence.expire();
    } catch (RuntimeException failure) {
      LOG.warn("Failure evidence cleanup postponed: {}", failure.getClass().getSimpleName());
    }
    for (int i = 0; i < 16; i++) {
      try {
        if (!evidence.loadNext()) return;
      } catch (RuntimeException failure) {
        LOG.warn("Failure evidence retrieval postponed: {}", failure.getClass().getSimpleName());
      }
    }
  }
}
