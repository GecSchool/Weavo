package com.weavo.ingestion.job;

import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import software.amazon.awssdk.services.sqs.SqsClient;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
    name = "weavo.jobs.consume-enabled",
    havingValue = "true",
    matchIfMissing = true)
@EnableScheduling
public class CommandListener {
  private static final Logger LOG = LoggerFactory.getLogger(CommandListener.class);

  private static final int VISIBILITY_SECONDS = 60;

  private final ScheduledExecutorService heartbeats = Executors.newSingleThreadScheduledExecutor();
  private final SqsClient sqs;
  private final String queue;
  private final CommandHandler handler;
  private final ResultOutbox outbox;

  public CommandListener(
      SqsClient sqs,
      @Value("${weavo.aws.ingestion-queue:${WEAVO_INGESTION_QUEUE:ingestion-jobs}}") String queue,
      CommandHandler handler,
      ResultOutbox outbox) {
    this.sqs = sqs;
    this.queue = queue;
    this.handler = handler;
    this.outbox = outbox;
  }

  @Bean
  @Profile("!local & !test")
  static SqsClient ingestionSqsClient() {
    return SqsClient.create();
  }

  @Scheduled(fixedDelayString = "${weavo.jobs.poll-ms:1000}")
  void poll() {
    try {
      boolean received = true;
      for (int count = 0; count < 10 && received; count++) {
        received = receive();
        publish();
      }
    } catch (RuntimeException failure) {
      LOG.warn("Ingestion poll failed cause={}", failure.getClass().getSimpleName());
    }
  }

  private void publish() {
    for (int count = 0; count < 32 && outbox.publishNext(); count++) {}
  }

  private boolean receive() {
    var url =
        sqs.getQueueUrl(r ->
                r.queueName(queue)
                    .overrideConfiguration(o -> o.apiCallTimeout(Duration.ofSeconds(3))))
            .queueUrl();
    var messages =
        sqs.receiveMessage(r ->
                r.queueUrl(url)
                    .maxNumberOfMessages(1)
                    .visibilityTimeout(VISIBILITY_SECONDS)
                    .overrideConfiguration(o -> o.apiCallTimeout(Duration.ofSeconds(5))))
            .messages();
    for (var message : messages) {
      var heartbeat =
          heartbeats.scheduleAtFixedRate(
              () -> extend(url, message.receiptHandle()), 20, 20, TimeUnit.SECONDS);
      try {
        handler.handle(message.body());
        sqs.deleteMessage(r -> r.queueUrl(url).receiptHandle(message.receiptHandle()));
      } catch (RuntimeException failure) {
        LOG.warn(
            "Command not acknowledged messageId={} cause={}",
            message.messageId(),
            failure.getClass().getSimpleName());
      } finally {
        heartbeat.cancel(false);
      }
    }
    return !messages.isEmpty();
  }

  // 적재가 길어지는 동안 같은 메시지를 다른 소비자가 다시 받지 않게 한다.
  private void extend(String url, String receipt) {
    try {
      sqs.changeMessageVisibility(r ->
          r.queueUrl(url)
              .receiptHandle(receipt)
              .visibilityTimeout(VISIBILITY_SECONDS)
              .overrideConfiguration(o -> o.apiCallTimeout(Duration.ofSeconds(5))));
    } catch (RuntimeException failure) {
      LOG.warn("Visibility not extended cause={}", failure.getClass().getSimpleName());
    }
  }

  @PreDestroy
  void stopHeartbeats() {
    heartbeats.shutdownNow();
  }
}
