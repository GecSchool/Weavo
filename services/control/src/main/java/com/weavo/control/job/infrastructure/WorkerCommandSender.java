package com.weavo.control.job.infrastructure;

import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;

@Component
public class WorkerCommandSender {
  private final ObjectProvider<SqsClient> clients;
  private final java.util.Map<String, String> queues;

  public WorkerCommandSender(
      ObjectProvider<SqsClient> clients,
      @Value("${weavo.aws.analysis-queue:${WEAVO_ANALYSIS_QUEUE:analysis-jobs}}") String analysis,
      @Value("${weavo.aws.priority-queue:${WEAVO_PRIORITY_QUEUE:collection-priority-jobs}}")
          String priority,
      @Value("${weavo.aws.scheduled-queue:${WEAVO_SCHEDULED_QUEUE:collection-scheduled-jobs}}")
          String scheduled,
      @Value("${weavo.aws.ingestion-queue:${WEAVO_INGESTION_QUEUE:ingestion-jobs}}")
          String ingestion) {
    this.clients = clients;
    queues =
        java.util.Map.of(
            "analysis",
            analysis,
            "priority",
            priority,
            "scheduled",
            scheduled,
            "ingestion",
            ingestion);
  }

  public void send(String route, String body) {
    var sqs = clients.getObject();
    var queue =
        sqs.getQueueUrl(r ->
                r.queueName(queues.get(route))
                    .overrideConfiguration(o -> o.apiCallTimeout(Duration.ofSeconds(3))))
            .queueUrl();
    sqs.sendMessage(r ->
        r.queueUrl(queue)
            .messageBody(body)
            .overrideConfiguration(o -> o.apiCallTimeout(Duration.ofSeconds(5))));
  }
}
