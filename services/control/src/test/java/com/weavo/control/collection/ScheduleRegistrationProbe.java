package com.weavo.control.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.weavo.control.collection.application.CollectionSlots;
import com.weavo.control.collection.application.SourceSchedules;
import com.weavo.control.collection.infrastructure.SourceScheduler;
import com.weavo.testing.Messages;
import java.sql.Timestamp;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.scheduler.SchedulerClient;
import software.amazon.awssdk.services.scheduler.model.CreateScheduleRequest;
import software.amazon.awssdk.services.scheduler.model.CreateScheduleResponse;
import software.amazon.awssdk.services.scheduler.model.DeadLetterConfig;
import software.amazon.awssdk.services.scheduler.model.DeleteScheduleRequest;
import software.amazon.awssdk.services.scheduler.model.DeleteScheduleResponse;
import software.amazon.awssdk.services.scheduler.model.GetScheduleRequest;
import software.amazon.awssdk.services.scheduler.model.GetScheduleResponse;
import software.amazon.awssdk.services.scheduler.model.UpdateScheduleRequest;
import software.amazon.awssdk.services.scheduler.model.UpdateScheduleResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** DB의 공유 출처 및 등록 원장을 실제 Scheduler SDK 요청과 대조한다. */
public record ScheduleRegistrationProbe(
    ManualCollectionProbe fixture, InitialCollectionProbe initial, CollectionSlots slots) {
  private static final String GROUP = "source-collections";
  private static final String QUEUE =
      "arn:aws:sqs:ap-northeast-2:123456789012:collection-schedule-requests";
  private static final String ROLE =
      "arn:aws:iam::123456789012:role/collection-scheduler-execution";
  private static final String PREFIX =
      "arn:aws:scheduler:ap-northeast-2:123456789012:schedule/" + GROUP + "/";
  private static final int RETRIES = 3;
  private static final int MAX_AGE = 3600;

  public static void verifyUnconfirmed(ManualCollectionProbe fixture) {
    fixture
        .transactions()
        .executeWithoutResult(tx -> {
          tx.setRollbackOnly();
          var example = Messages.example("collection.execute").get("payload");
          var source = fixture.source(example);
          fixture.connect(fixture.project(UUID.randomUUID()), source, example);
          var sdk = mock(SchedulerClient.class);
          when(sdk.createSchedule(any(CreateScheduleRequest.class)))
              .thenThrow(SdkClientException.create("Response lost"))
              .thenReturn(
                  CreateScheduleResponse.builder()
                      .scheduleArn(PREFIX + "collect-" + source)
                      .build());
          when(sdk.getSchedule(any(GetScheduleRequest.class)))
              .thenThrow(SdkClientException.create("Unavailable"));
          var schedules =
              new SourceSchedules(
                  fixture.db(),
                  fixture.transactions(),
                  new SourceScheduler(sdk, fixture.json(), GROUP, QUEUE, ROLE, RETRIES, MAX_AGE));
          assertThat(schedules.reconcile(source)).isFalse();
          assertThat(
                  fixture
                      .db()
                      .sql(
                          """
                          SELECT schedule_arn IS NULL AND lease_id IS NULL AND failures=1
                          FROM collection_schedule WHERE source_id=?
                          """)
                      .param(source)
                      .query(Boolean.class)
                      .single())
              .isTrue();
          assertThat(schedules.pending()).doesNotContain(source);
          fixture
              .db()
              .sql(
                  """
                  UPDATE collection_schedule SET start_at=clock_timestamp()-interval '13 hours',
                    next_check_at=clock_timestamp()-interval '1 second' WHERE source_id=?
                  """)
              .param(source)
              .update();
          assertThat(schedules.pending()).contains(source);
          assertThat(schedules.reconcile(source)).isTrue();
          var sent = ArgumentCaptor.forClass(CreateScheduleRequest.class);
          verify(sdk, org.mockito.Mockito.times(2)).createSchedule(sent.capture());
          assertThat(sent.getValue().startDate()).isAfter(java.time.Instant.now());
        });
  }

  public Object observe(JsonNode input) {
    return fixture
        .transactions()
        .execute(tx -> {
          tx.setRollbackOnly();
          return exercise(input);
        });
  }

  private Object exercise(JsonNode input) {
    var sdk = mock(SchedulerClient.class);
    var sent = new AtomicReference<CreateScheduleRequest>();
    when(sdk.createSchedule(any(CreateScheduleRequest.class)))
        .thenAnswer(call -> {
          CreateScheduleRequest request = call.getArgument(0);
          sent.set(request);
          if (input.path("createTimeout").asBoolean(false))
            throw SdkClientException.create("Scheduler response lost");
          return CreateScheduleResponse.builder().scheduleArn(PREFIX + request.name()).build();
        });
    when(sdk.getSchedule(any(GetScheduleRequest.class)))
        .thenAnswer(call -> {
          GetScheduleRequest request = call.getArgument(0);
          var existing = sent.get();
          assertThat(request.name()).isEqualTo(existing.name());
          assertThat(request.groupName()).isEqualTo(GROUP);
          return remote(existing, input.has("update"));
        });
    var schedules =
        new SourceSchedules(
            fixture.db(),
            fixture.transactions(),
            new SourceScheduler(sdk, fixture.json(), GROUP, QUEUE, ROLE, RETRIES, MAX_AGE));
    var before =
        fixture.db().sql("SELECT clock_timestamp()").query(Timestamp.class).single().toInstant();
    UUID source;
    if (input.has("firstConnection")) {
      source = firstConnection();
    } else {
      var example = Messages.example("collection.execute").get("payload");
      source = fixture.source(example);
      fixture.connect(fixture.project(UUID.randomUUID()), source, example);
    }
    assertThat(schedules.pending()).contains(source);
    assertThat(schedules.reconcile(source)).isTrue();
    var created = sent.get();
    assertThat(created.name()).isEqualTo("collect-" + source);
    assertThat(created.groupName()).isEqualTo(GROUP);
    assertThat(created.startDate()).isAfter(before);
    assertThat(created.scheduleExpression()).isEqualTo("rate(12 hours)");
    assertThat(created.stateAsString()).isEqualTo("ENABLED");
    assertThat(created.flexibleTimeWindow().modeAsString()).isEqualTo("OFF");
    assertThat(created.target().arn()).isEqualTo(QUEUE);
    assertThat(created.target().roleArn()).isEqualTo(ROLE);
    var signal = Messages.example("collection.schedule.triggered");
    var payload = (ObjectNode) signal.get("payload");
    payload
        .put("source_id", source.toString())
        .put("scheduled_at", "<aws.scheduler.scheduled-time>");
    assertThat(fixture.json().readTree(created.target().input())).isEqualTo(signal);
    boolean registered =
        fixture
            .db()
            .sql(
                """
                SELECT schedule_arn=? AND start_at=? FROM collection_schedule WHERE source_id=?
                """)
            .params(PREFIX + created.name(), Timestamp.from(created.startDate()), source)
            .query(Boolean.class)
            .single();
    assertThat(registered).isTrue();
    assertThat(schedules.pending()).doesNotContain(source);
    if (input.has("firstConnection"))
      return Map.of("scheduled", registered, "immediateInitial", initialRequests(source) == 1);
    if (input.has("activeConnections")) {
      clearInvocations(sdk);
      assertThat(firstConnection()).isEqualTo(source);
      assertThat(
              fixture
                  .db()
                  .sql("SELECT count(*) FROM project_source WHERE source_id=? AND status='ACTIVE'")
                  .param(source)
                  .query(Integer.class)
                  .single())
          .isEqualTo(input.get("activeConnections").intValue());
      assertThat(schedules.reconcile(source)).isTrue();
      verify(sdk).getSchedule(any(GetScheduleRequest.class));
      assertThat(calls(sdk, "updateSchedule")).isZero();
      return Map.of(
          "creates", calls(sdk, "createSchedule"), "initialRequests", initialRequests(source));
    }
    if (input.has("createTimeout"))
      return Map.of(
          "creates", calls(sdk, "createSchedule"), "getSchedule", calls(sdk, "getSchedule"));
    if (input.has("update")) {
      when(sdk.updateSchedule(any(UpdateScheduleRequest.class)))
          .thenReturn(
              UpdateScheduleResponse.builder().scheduleArn(PREFIX + created.name()).build());
      assertThat(schedules.reconcile(source)).isTrue();
      var captured = ArgumentCaptor.forClass(UpdateScheduleRequest.class);
      verify(sdk).updateSchedule(captured.capture());
      var update = captured.getValue();
      assertThat(update.name()).isEqualTo(created.name());
      assertThat(update.scheduleExpression()).isEqualTo(created.scheduleExpression());
      assertThat(update.target().arn()).isEqualTo(QUEUE);
      var prior = remote(created, true);
      boolean preserved =
          prior.description().equals(update.description())
              && prior.endDate().equals(update.endDate())
              && prior.kmsKeyArn().equals(update.kmsKeyArn())
              && prior.target().deadLetterConfig().equals(update.target().deadLetterConfig());
      return Map.of("unrelatedOptionsPreserved", preserved);
    }
    if (input.has("remaining")) {
      fixture
          .db()
          .sql("UPDATE project_source SET status='DELETED' WHERE source_id=?")
          .param(source)
          .update();
      when(sdk.deleteSchedule(any(DeleteScheduleRequest.class)))
          .thenReturn(DeleteScheduleResponse.builder().build());
      assertThat(schedules.reconcile(source)).isTrue();
      var captured = ArgumentCaptor.forClass(DeleteScheduleRequest.class);
      verify(sdk).deleteSchedule(captured.capture());
      assertThat(captured.getValue().name()).isEqualTo(created.name());
      assertThat(captured.getValue().groupName()).isEqualTo(GROUP);
      payload.put("scheduled_at", created.startDate().toString());
      assertThat(slots.receive(signal)).isFalse();
      assertThat(fixture.dispatch().dispatch(source)).isFalse();
      boolean removed =
          fixture
              .db()
              .sql(
                  """
                  SELECT NOT EXISTS(SELECT 1 FROM collection_schedule WHERE source_id=? AND schedule_arn IS NOT NULL)
                  """)
              .param(source)
              .query(Boolean.class)
              .single();
      return Map.of("scheduleRemoved", removed, "jobs", fixture.collections(source));
    }
    if (input.has("sendFailed")) {
      // SQS 전달 실패 시 재전송은 Scheduler의 정책에 맡긴다.
      var policy = created.target().retryPolicy();
      return Map.of(
          "schedulerRetry",
          policy.maximumRetryAttempts() == RETRIES && policy.maximumEventAgeInSeconds() == MAX_AGE,
          "collections",
          fixture.collections(source));
    }
    String arn = created.target().arn();
    String expression = created.scheduleExpression();
    return Map.of(
        "creates",
        calls(sdk, "createSchedule"),
        "intervalHours",
        Integer.parseInt(expression.substring(5, expression.indexOf(' '))),
        "queue",
        arn.substring(arn.lastIndexOf(':') + 1));
  }

  private GetScheduleResponse remote(CreateScheduleRequest created, boolean changed) {
    var target = created.target();
    if (changed)
      target =
          target.toBuilder()
              .arn(QUEUE + "-old")
              .deadLetterConfig(DeadLetterConfig.builder().arn(QUEUE + "-dead").build())
              .build();
    var existing =
        GetScheduleResponse.builder()
            .name(created.name())
            .groupName(created.groupName())
            .arn(PREFIX + created.name())
            .scheduleExpression(created.scheduleExpression())
            .flexibleTimeWindow(created.flexibleTimeWindow())
            .state(created.state())
            .startDate(created.startDate())
            .target(target);
    if (changed)
      existing
          .description("shared source")
          .endDate(created.startDate().plusSeconds(86400))
          .kmsKeyArn(
              "arn:aws:kms:ap-northeast-2:123456789012:key/00000000-0000-4000-8000-000000000001");
    return existing.build();
  }

  private UUID firstConnection() {
    var link = initial.startConnection();
    // 최초 수집은 등록 요청 전에 이미 발행한다. 이후 적재 성공으로 연결이 활성화된 상태를 구성한다.
    return fixture
        .db()
        .sql(
            """
            UPDATE project_source SET status='ACTIVE' WHERE project_source_id=? AND status='APPLYING'
            RETURNING source_id
            """)
        .param(link)
        .query(UUID.class)
        .single();
  }

  private int initialRequests(UUID source) {
    return fixture
        .db()
        .sql(
            """
            SELECT count(*) FROM job j JOIN outbox o USING(job_id)
            WHERE j.source_id=? AND o.message_type='collection.execute'
              AND o.payload->'payload'->>'execution_reason'='INITIAL'
            """)
        .param(source)
        .query(Integer.class)
        .single();
  }

  private static int calls(SchedulerClient sdk, String method) {
    return (int)
        mockingDetails(sdk).getInvocations().stream()
            .filter(i -> method.equals(i.getMethod().getName()))
            .count();
  }
}
