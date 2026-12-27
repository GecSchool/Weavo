package com.weavo.control.collection.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.weavo.control.collection.application.CollectionSlots;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlRequest;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlResponse;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;
import tools.jackson.databind.json.JsonMapper;

class ScheduleSignalListenerTest {
  private static final String QUEUE = "collection-schedule-requests";
  private static final String URL = "http://127.0.0.1:4566/000000000000/" + QUEUE;
  private final JsonMapper json = JsonMapper.shared();
  private final SqsClient sqs = mock(SqsClient.class);
  private final CollectionSlots slots = mock(CollectionSlots.class);
  private final ScheduleSignalListener listener =
      new ScheduleSignalListener(sqs, QUEUE, json, slots);

  @AfterEach
  void stop() {
    listener.stop();
  }

  @Test
  void acknowledgesAcceptedAndIgnoredSignalsOnlyAfterProcessing() {
    var signal =
        json.createObjectNode()
            .put("format_version", 1)
            .put("event_type", "collection.schedule.triggered");
    signal
        .putObject("payload")
        .put("source_id", UUID.randomUUID().toString())
        .put("scheduled_at", "2026-11-08T00:20:00Z");
    when(sqs.getQueueUrl(any(GetQueueUrlRequest.class)))
        .thenReturn(GetQueueUrlResponse.builder().queueUrl(URL).build());
    when(sqs.receiveMessage(any(ReceiveMessageRequest.class)))
        .thenReturn(
            ReceiveMessageResponse.builder()
                .messages(
                    message("malformed", "not-json"),
                    message("retry", signal.toString()),
                    message("new", signal.toString()),
                    message("duplicate", signal.toString()))
                .build());
    when(slots.receive(signal)).thenThrow(new IllegalStateException()).thenReturn(true, false);

    listener.receiveBatch();

    var order = inOrder(sqs, slots);
    var queue = ArgumentCaptor.forClass(GetQueueUrlRequest.class);
    order.verify(sqs).getQueueUrl(queue.capture());
    assertThat(queue.getValue().queueName()).isEqualTo(QUEUE);
    var poll = ArgumentCaptor.forClass(ReceiveMessageRequest.class);
    order.verify(sqs).receiveMessage(poll.capture());
    assertThat(poll.getValue().queueUrl()).isEqualTo(URL);
    assertThat(poll.getValue().waitTimeSeconds()).isPositive();
    var ack = ArgumentCaptor.forClass(DeleteMessageRequest.class);
    order.verify(slots, times(2)).receive(signal);
    order.verify(sqs).deleteMessage(ack.capture());
    order.verify(slots).receive(signal);
    order.verify(sqs).deleteMessage(ack.capture());
    assertThat(ack.getAllValues()).extracting(DeleteMessageRequest::queueUrl).containsOnly(URL);
    assertThat(ack.getAllValues())
        .extracting(DeleteMessageRequest::receiptHandle)
        .containsExactly("new", "duplicate");
    verifyNoMoreInteractions(sqs, slots);
  }

  @Test
  void queueFailureLeavesEveryMessageUnacknowledged() {
    when(sqs.getQueueUrl(any(GetQueueUrlRequest.class))).thenThrow(new IllegalStateException());
    listener.receiveBatch();
    verifyNoInteractions(slots);
    verify(sqs, never()).deleteMessage(any(DeleteMessageRequest.class));
  }

  private static Message message(String receipt, String body) {
    return Message.builder().receiptHandle(receipt).body(body).build();
  }
}
