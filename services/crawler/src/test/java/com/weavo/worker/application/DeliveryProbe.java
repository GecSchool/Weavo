package com.weavo.worker.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.weavo.crawler.collection.application.CollectionJobHandlers;
import com.weavo.crawler.collection.infrastructure.messaging.CollectionJobProcessor;
import com.weavo.crawler.collection.infrastructure.messaging.ContractJson;
import com.weavo.testing.Messages;
import com.weavo.worker.infrastructure.AwsJobTransport;
import com.weavo.worker.infrastructure.ControlAttemptClient;
import java.time.*;
import java.util.*;
import tools.jackson.databind.JsonNode;

public final class DeliveryProbe {
  private DeliveryProbe() {}

  public static Object observe(JsonNode in) throws Exception {
    var transport = mock(AwsJobTransport.class);
    var control = mock(ControlAttemptClient.class);
    var now = Instant.now();
    var timing =
        new WorkerTiming(
            Duration.ofSeconds(2),
            Duration.ofSeconds(30),
            Duration.ofSeconds(15),
            Duration.ofSeconds(1),
            Duration.ofSeconds(15));
    var delivery =
        new AwsJobTransport.Delivery(
            "scheduled", "receipt", Messages.example("collection.execute").toString());
    var processor =
        spy(new CollectionJobProcessor(new ContractJson(), CollectionJobHandlers.forTesting()));
    var job = processor.read(delivery.body());
    boolean busy = in.path("claim").asText("").equals("BUSY");
    boolean lost = in.path("responseLost").asBoolean();
    if (lost)
      when(control.claim(eq(job.id()), any()))
          .thenThrow(new ControlAttemptClient.ControlFailure("no response", true));
    else
      when(control.claim(eq(job.id()), any()))
          .thenReturn(
              new ControlAttemptClient.Claim(
                  busy ? ControlAttemptClient.Status.BUSY : ControlAttemptClient.Status.ACQUIRED,
                  now.plusSeconds(30)));
    var saved = new HashMap<String, String>();
    doAnswer(call -> saved.put(call.getArgument(0), call.getArgument(1)))
        .when(transport)
        .store(any(), any());
    doAnswer(
            call -> {
              assertThat(saved.values()).contains(call.getArgument(0, String.class));
              throw software.amazon.awssdk.core.exception.SdkClientException.create(
                  "publish failed");
            })
        .when(transport)
        .publish(any());
    try (var worker = new JobWorker<>(processor, transport, control, timing, Clock.systemUTC())) {
      worker.handle(delivery);
    }
    int executions =
        (int)
            mockingDetails(processor).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("execute"))
                .count();
    boolean ack =
        mockingDetails(transport).getInvocations().stream()
            .anyMatch(i -> i.getMethod().getName().equals("delete"));
    if (lost) {
      verify(control, times(2)).claim(eq(job.id()), any());
      verify(transport).close();
      verifyNoMoreInteractions(transport);
      return Map.of("unauthorizedExecutions", executions);
    }
    if (busy) {
      verify(transport, never()).recordExecutionStart(any());
      verify(transport, never()).publish(any());
      return Map.of(
          "siteRequests",
          executions,
          "ack",
          ack,
          "visibilityExtended",
          mockingDetails(transport).getInvocations().stream()
              .anyMatch(i ->
                  i.getMethod().getName().equals("changeVisibility")
                      && i.getArgument(0).equals(delivery)));
    }
    verify(transport, atLeastOnce()).publish(any());
    return Map.of("ack", ack, "resultStored", !saved.isEmpty());
  }
}
