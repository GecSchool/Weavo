package com.weavo.control.collection.infrastructure;

import com.weavo.control.collection.application.SourceSchedules;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

final class ScheduleWorker {
  private static final Logger LOG = LoggerFactory.getLogger(ScheduleWorker.class);
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private final SourceSchedules schedules;
  private Future<?> running;

  ScheduleWorker(SourceSchedules schedules) {
    this.schedules = schedules;
  }

  @Scheduled(fixedDelayString = "${weavo.scheduler.poll-ms:15000}")
  synchronized void poll() {
    if (worker.isShutdown() || running != null && !running.isDone()) return;
    running =
        worker.submit(() -> {
          try {
            for (var source : schedules.pending()) {
              if (Thread.currentThread().isInterrupted()) return;
              schedules.reconcile(source);
            }
          } catch (RuntimeException failure) {
            LOG.warn("Schedule check deferred ({})", failure.getClass().getSimpleName());
          }
        });
  }

  @PreDestroy
  synchronized void stop() {
    worker.shutdownNow();
  }
}
