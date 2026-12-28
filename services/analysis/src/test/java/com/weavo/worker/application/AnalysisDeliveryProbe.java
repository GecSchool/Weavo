package com.weavo.worker.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.weavo.analysis.approval.application.FinalAnalysisTest;
import com.weavo.testing.Messages;
import com.weavo.worker.infrastructure.AwsJobTransport;
import com.weavo.worker.infrastructure.ControlAttemptClient;
import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import java.time.*;
import java.util.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

public final class AnalysisDeliveryProbe {
  private AnalysisDeliveryProbe() {}

  public static Object observe(JsonNode in) throws Exception {
    var storage = new LinkedHashMap<String, byte[]>();
    var transport = mock(AwsJobTransport.class);
    var control = mock(ControlAttemptClient.class);
    var now = Instant.now();
    boolean lost = in.path("leaseLost").asBoolean();
    var timing =
        new WorkerTiming(
            lost ? Duration.ofMillis(15) : Duration.ofSeconds(2),
            Duration.ofSeconds(30),
            Duration.ofSeconds(15),
            Duration.ofSeconds(1),
            Duration.ofSeconds(15));
    var input = Messages.example("analysis.execute");
    var payload = (ObjectNode) input.path("payload");
    var sources = payload.putArray("sources");
    for (int i = 0; i < in.path("sources").asInt(2); i++) {
      sources
          .addObject()
          .put("project_source_id", UUID.randomUUID().toString())
          .putNull("source_id")
          .put("url", "https://source" + i + ".example/notices");
    }
    var json = JsonMapper.shared();
    var body =
        new com.weavo.analysis.job.infrastructure.messaging.ContractJson()
            .writeCommand(
                new CommandEnvelope<>(
                    1,
                    "analysis.execute",
                    UUID.randomUUID().toString(),
                    null,
                    now.toString(),
                    now.plusSeconds(90).toString(),
                    payload));
    var delivery = new AwsJobTransport.Delivery("queue", "receipt", body);
    when(control.claim(any(), any()))
        .thenReturn(
            new ControlAttemptClient.Claim(
                ControlAttemptClient.Status.ACQUIRED, now.plusSeconds(30)));
    var events = new ArrayList<String>();
    var stored = new HashSet<String>();
    var publishedAfterWrite = new ArrayList<Boolean>();
    doAnswer(
            call -> {
              if (in.path("resultWriteFailed").asBoolean())
                throw new IllegalStateException("result storage unavailable");
              stored.add(call.getArgument(1));
              return null;
            })
        .when(transport)
        .store(any(), any());
    doAnswer(
            call -> {
              String message = call.getArgument(0);
              var event = json.readTree(message);
              events.add(event.path("event_type").stringValue());
              publishedAfterWrite.add(
                  stored.contains(message)
                      && event
                          .at("/payload/source_results")
                          .valueStream()
                          .allMatch(source ->
                              storage.containsKey(source.at("/intermediate_ref/key").asText(""))
                                  && storage.containsKey(source.at("/sample_ref/key").asText(""))));
              return null;
            })
        .when(transport)
        .publish(any());
    var processor = FinalAnalysisTest.recommendation(2, storage);
    processor.read(body);
    if (lost) {
      when(control.heartbeat(any(), any()))
          .thenThrow(new ControlAttemptClient.ControlFailure("lost response", true));
      var guarded =
          new JobProcessor<
              com.weavo.analysis.job.infrastructure.messaging.Messages.AnalysisExecute>() {
            public Job<com.weavo.analysis.job.infrastructure.messaging.Messages.AnalysisExecute>
                read(String body) {
              return processor.read(body);
            }

            public Result execute(
                Job<com.weavo.analysis.job.infrastructure.messaging.Messages.AnalysisExecute> job,
                AttemptContext attempt)
                throws InterruptedException {
              long until = System.nanoTime() + Duration.ofSeconds(3).toNanos();
              while (!attempt.isCancellationRequested() && System.nanoTime() < until)
                Thread.sleep(2);
              assertThat(attempt.isCancellationRequested()).isTrue();
              return processor.execute(job, attempt);
            }
          };
      try (var worker = new JobWorker<>(guarded, transport, control, timing, Clock.systemUTC())) {
        worker.handle(delivery);
      }
      verify(control, times(2)).heartbeat(any(), any());
      verify(transport, never()).store(any(), any());
      verify(transport, never()).delete(delivery);
      return Map.of("acceptedWithoutLease", !events.isEmpty());
    }
    try (var worker = new JobWorker<>(processor, transport, control, timing, Clock.systemUTC())) {
      worker.handle(delivery);
    }
    if (in.path("resultWriteFailed").asBoolean()) {
      verify(transport).store(any(), any());
      return Map.of(
          "ack",
          mockingDetails(transport).getInvocations().stream()
              .anyMatch(i -> i.getMethod().getName().equals("delete")),
          "successEvents",
          events.size());
    }
    verify(transport).delete(delivery);
    assertThat(events).hasSize(1);
    return Map.of(
        "intermediates",
        storage.keySet().stream().filter(k -> k.contains("/intermediate/")).count(),
        "samples",
        storage.keySet().stream().filter(k -> k.endsWith("/sample.json")).count(),
        "events",
        events,
        "storedBeforeEvent",
        publishedAfterWrite.getFirst());
  }
}
