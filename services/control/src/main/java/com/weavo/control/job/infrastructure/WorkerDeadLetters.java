package com.weavo.control.job.infrastructure;

import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnProperty(name = "weavo.jobs.dlq-enabled", havingValue = "true")
public class WorkerDeadLetters {
  private final SqsClient sqs;
  private final OutboxPublisher outbox;
  private final ObjectMapper json;
  private final String[] queues;

  public WorkerDeadLetters(
      SqsClient sqs,
      OutboxPublisher outbox,
      ObjectMapper json,
      @Value(
              "${weavo.jobs.dlq-queues:analysis-jobs-dlq,collection-priority-jobs-dlq,collection-scheduled-jobs-dlq,ingestion-jobs-dlq}")
          String[] queues) {
    this.sqs = sqs;
    this.outbox = outbox;
    this.json = json;
    this.queues = queues;
  }

  @Scheduled(fixedDelayString = "${weavo.jobs.dlq-poll-ms:5000}")
  public void poll() {
    for (var queue : queues) {
      try {
        var url = sqs.getQueueUrl(b -> b.queueName(queue)).queueUrl();
        for (var message :
            sqs.receiveMessage(b -> b.queueUrl(url).maxNumberOfMessages(10)).messages()) {
          var id = UUID.fromString(json.readTree(message.body()).path("job_id").stringValue());
          if (outbox.inspectDeadLetter(id, message.body())) {
            sqs.deleteMessage(b -> b.queueUrl(url).receiptHandle(message.receiptHandle()));
          }
        }
      } catch (RuntimeException failure) {
        LoggerFactory.getLogger(WorkerDeadLetters.class)
            .warn("DLQ inspection failed for {}: {}", queue, failure.getClass().getSimpleName());
      }
    }
  }
}
