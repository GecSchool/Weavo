package com.weavo.control.collection.infrastructure;

import com.weavo.control.collection.application.CollectionSlots;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;

@Component
@ConditionalOnProperty(
    name = "weavo.jobs.dispatch-enabled",
    havingValue = "true",
    matchIfMissing = true)
public class ScheduleSignalListener {
  private static final Logger LOG = LoggerFactory.getLogger(ScheduleSignalListener.class);
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private final SqsClient sqs;
  private final GetQueueUrlRequest queue;
  private final ObjectReader reader;
  private final CollectionSlots slots;
  private Future<?> active;

  public ScheduleSignalListener(
      SqsClient sqs,
      @Value("${weavo.aws.schedule-queue:${WEAVO_SCHEDULE_QUEUE:collection-schedule-requests}}")
          String queue,
      ObjectMapper json,
      CollectionSlots slots) {
    this.sqs = sqs;
    this.queue =
        GetQueueUrlRequest.builder()
            .queueName(queue)
            .overrideConfiguration(o -> o.apiCallTimeout(Duration.ofSeconds(3)))
            .build();
    this.reader = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    this.slots = slots;
  }

  // 다른 큐의 발행·결과 처리를 막지 않고 한 번에 한 묶음만 기다린다.
  @Scheduled(fixedDelayString = "${weavo.collection.schedule-poll-ms:2000}")
  synchronized void poll() {
    if (!worker.isShutdown() && (active == null || active.isDone())) {
      active = worker.submit(this::receiveBatch);
    }
  }

  void receiveBatch() {
    try {
      var url = sqs.getQueueUrl(queue).queueUrl();
      var request =
          ReceiveMessageRequest.builder()
              .queueUrl(url)
              .maxNumberOfMessages(10)
              .waitTimeSeconds(10)
              .visibilityTimeout(60)
              .overrideConfiguration(o -> o.apiCallTimeout(Duration.ofSeconds(15)))
              .build();
      for (var message : sqs.receiveMessage(request).messages()) {
        try {
          // 이미 처리한 슬롯과 비활성 출처도 DB 처리가 정상 반환한 뒤에는 삭제한다.
          slots.receive(reader.readTree(message.body()));
          sqs.deleteMessage(
              DeleteMessageRequest.builder()
                  .queueUrl(url)
                  .receiptHandle(message.receiptHandle())
                  .overrideConfiguration(o -> o.apiCallTimeout(Duration.ofSeconds(3)))
                  .build());
        } catch (RuntimeException failure) {
          LOG.warn("Schedule signal not acknowledged cause={}", failure.getClass().getSimpleName());
        }
      }
    } catch (RuntimeException failure) {
      LOG.warn("Schedule queue poll failed cause={}", failure.getClass().getSimpleName());
    }
  }

  @PreDestroy
  synchronized void stop() {
    worker.shutdownNow();
  }
}
