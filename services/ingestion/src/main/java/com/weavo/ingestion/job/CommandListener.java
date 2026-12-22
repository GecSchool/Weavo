package com.weavo.ingestion.job;

import java.time.Duration;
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
      receive();
      for (int count = 0; count < 32 && outbox.publishNext(); count++) {}
    } catch (RuntimeException failure) {
      LOG.warn("Ingestion poll failed cause={}", failure.getClass().getSimpleName());
    }
  }

  private void receive() {
    var url =
        sqs.getQueueUrl(r ->
                r.queueName(queue)
                    .overrideConfiguration(o -> o.apiCallTimeout(Duration.ofSeconds(3))))
            .queueUrl();
    var messages =
        sqs.receiveMessage(r ->
                r.queueUrl(url)
                    .maxNumberOfMessages(10)
                    .visibilityTimeout(60)
                    .overrideConfiguration(o -> o.apiCallTimeout(Duration.ofSeconds(5))))
            .messages();
    for (var message : messages) {
      try {
        handler.handle(message.body());
        sqs.deleteMessage(r -> r.queueUrl(url).receiptHandle(message.receiptHandle()));
      } catch (RuntimeException failure) {
        LOG.warn(
            "Command not acknowledged messageId={} cause={}",
            message.messageId(),
            failure.getClass().getSimpleName());
      }
    }
  }
}
