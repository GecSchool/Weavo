package com.weavo.ingestion.job;

import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;

@Component
public class ResultQueue {
  private final ObjectProvider<SqsClient> clients;
  private final String name;

  public ResultQueue(
      ObjectProvider<SqsClient> clients,
      @Value("${weavo.aws.result-queue:${WEAVO_RESULT_QUEUE:control-results}}") String name) {
    this.clients = clients;
    this.name = name;
  }

  public void send(String body) {
    var sqs = clients.getObject();
    var url =
        sqs.getQueueUrl(r ->
                r.queueName(name)
                    .overrideConfiguration(o -> o.apiCallTimeout(Duration.ofSeconds(3))))
            .queueUrl();
    sqs.sendMessage(r ->
        r.queueUrl(url)
            .messageBody(body)
            .overrideConfiguration(o -> o.apiCallTimeout(Duration.ofSeconds(5))));
  }
}
