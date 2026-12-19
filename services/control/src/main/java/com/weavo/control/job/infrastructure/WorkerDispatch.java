package com.weavo.control.job.infrastructure;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import software.amazon.awssdk.services.sqs.SqsClient;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
    name = "weavo.jobs.dispatch-enabled",
    havingValue = "true",
    matchIfMissing = true)
@EnableScheduling
public class WorkerDispatch {
  private final OutboxPublisher outbox;

  public WorkerDispatch(OutboxPublisher outbox) {
    this.outbox = outbox;
  }

  @Bean
  @Profile("!local & !test")
  SqsClient workerSqsClient() {
    return SqsClient.create();
  }

  @Scheduled(fixedDelayString = "${weavo.jobs.poll-ms:1000}")
  void dispatch() {
    for (int count = 0; count < 32; count++) {
      if (!outbox.publishNext()) break;
    }
  }
}
