package com.weavo.worker.infrastructure;

import static org.mockito.Mockito.*;

import java.util.*;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.*;
import tools.jackson.databind.JsonNode;

public final class QueueProbe {
  private QueueProbe() {}

  public static Object observe(JsonNode input) {
    var sqs = mock(SqsClient.class, org.mockito.Answers.CALLS_REAL_METHODS);
    var remaining = new HashMap<String, Integer>();
    remaining.put(
        "priority", input.path("priority").asInt(5) + input.path("startedPriority").asInt(0));
    remaining.put("scheduled", input.path("scheduled").asInt(1));
    doAnswer(
            call -> {
              GetQueueUrlRequest req = call.getArgument(0);
              return GetQueueUrlResponse.builder().queueUrl(req.queueName()).build();
            })
        .when(sqs)
        .getQueueUrl(any(GetQueueUrlRequest.class));
    doAnswer(
            call -> {
              ReceiveMessageRequest req = call.getArgument(0);
              var queue = req.queueUrl();
              if (remaining.get(queue) == 0) return ReceiveMessageResponse.builder().build();
              remaining.compute(queue, (k, n) -> n - 1);
              return ReceiveMessageResponse.builder()
                  .messages(
                      Message.builder()
                          .receiptHandle(UUID.randomUUID().toString())
                          .body(queue)
                          .build())
                  .build();
            })
        .when(sqs)
        .receiveMessage(any(ReceiveMessageRequest.class));
    var transport =
        new AwsJobTransport(
            sqs, mock(S3Client.class), "bucket", List.of("priority", "scheduled"), "result");
    transport.prepare();
    var starts = new ArrayList<String>();
    int count = input.path("startedPriority").asInt(4);
    for (int i = 0; i < count; i++) {
      var delivery = transport.receive(30);
      transport.recordExecutionStart(delivery);
      starts.add(delivery.queueUrl());
    }
    if (!input.has("startedPriority")) return Map.of("firstFour", starts);
    for (int i = 0; i < input.path("busy").asInt(0); i++) transport.receive(30);
    return Map.of("next", transport.receive(30).queueUrl());
  }
}
