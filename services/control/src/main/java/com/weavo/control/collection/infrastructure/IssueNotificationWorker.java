package com.weavo.control.collection.infrastructure;

import com.weavo.control.collection.application.IssueNotifications;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
final class IssueNotificationWorker {
  private static final Logger LOG = LoggerFactory.getLogger(IssueNotificationWorker.class);
  private final IssueNotifications notifications;
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private Future<?> running;

  IssueNotificationWorker(IssueNotifications notifications) {
    this.notifications = notifications;
  }

  @Scheduled(fixedDelayString = "${weavo.notifications.poll-ms:5000}")
  synchronized void poll() {
    if (worker.isShutdown() || running != null && !running.isDone()) return;
    running =
        worker.submit(() -> {
          try {
            for (int i = 0; i < 16 && !Thread.currentThread().isInterrupted(); i++) {
              if (!notifications.sendNext()) break;
            }
          } catch (RuntimeException failure) {
            LOG.warn("Issue notification check deferred ({})", failure.getClass().getSimpleName());
          }
        });
  }

  @PreDestroy
  synchronized void stop() {
    worker.shutdownNow();
  }
}
