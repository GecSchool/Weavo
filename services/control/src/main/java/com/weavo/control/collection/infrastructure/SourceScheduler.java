package com.weavo.control.collection.infrastructure;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;
import software.amazon.awssdk.services.scheduler.SchedulerClient;
import software.amazon.awssdk.services.scheduler.model.CreateScheduleRequest;
import software.amazon.awssdk.services.scheduler.model.DeleteScheduleRequest;
import software.amazon.awssdk.services.scheduler.model.FlexibleTimeWindow;
import software.amazon.awssdk.services.scheduler.model.FlexibleTimeWindowMode;
import software.amazon.awssdk.services.scheduler.model.GetScheduleRequest;
import software.amazon.awssdk.services.scheduler.model.GetScheduleResponse;
import software.amazon.awssdk.services.scheduler.model.ResourceNotFoundException;
import software.amazon.awssdk.services.scheduler.model.RetryPolicy;
import software.amazon.awssdk.services.scheduler.model.ScheduleState;
import software.amazon.awssdk.services.scheduler.model.Target;
import software.amazon.awssdk.services.scheduler.model.UpdateScheduleRequest;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 출처별 고정 이름으로 등록하고 응답을 잃은 경우에는 실제 등록 상태를 대조한다. */
public class SourceScheduler {
  private static final String INTERVAL = "rate(12 hours)";
  private static final FlexibleTimeWindow WINDOW =
      FlexibleTimeWindow.builder().mode(FlexibleTimeWindowMode.OFF).build();
  private final SchedulerClient client;
  private final ObjectMapper json;
  private final String group;
  private final String queueArn;
  private final String roleArn;
  private final RetryPolicy retry;

  public SourceScheduler(
      SchedulerClient client,
      ObjectMapper json,
      String group,
      String queueArn,
      String roleArn,
      int retries,
      int maxAgeSeconds) {
    this.client = client;
    this.json = json;
    this.group = group;
    this.queueArn = queueArn;
    this.roleArn = roleArn;
    this.retry =
        RetryPolicy.builder()
            .maximumRetryAttempts(retries)
            .maximumEventAgeInSeconds(maxAgeSeconds)
            .build();
  }

  public String ensure(UUID source, Instant start, boolean registered) {
    String name = "collect-" + source;
    var input =
        json.createObjectNode()
            .put("format_version", 1)
            .put("event_type", "collection.schedule.triggered");
    input
        .putObject("payload")
        .put("source_id", source.toString())
        .put("scheduled_at", "<aws.scheduler.scheduled-time>");
    var existing = registered ? find(name) : null;
    if (existing == null) {
      // 원격 일정이 사라진 경우 원래 12시간 간격을 유지하면서 다음 미래 시각부터 복구한다.
      long elapsed = Instant.now().getEpochSecond() - start.getEpochSecond();
      if (elapsed >= 0) start = start.plusSeconds((elapsed / 43200 + 1) * 43200);
      var create =
          CreateScheduleRequest.builder()
              .name(name)
              .groupName(group)
              .scheduleExpression(INTERVAL)
              .startDate(start)
              .state(ScheduleState.ENABLED)
              .flexibleTimeWindow(WINDOW)
              .target(target(null, input))
              .build();
      return confirm(name, start, input, () -> client.createSchedule(create).scheduleArn());
    }
    if (matches(existing, name, start, input)) return existing.arn();

    // UpdateSchedule은 생략된 선택 설정을 초기화하므로 관리 대상 외의 설정도 전달한다.
    var update =
        UpdateScheduleRequest.builder()
            .name(name)
            .groupName(group)
            .scheduleExpression(INTERVAL)
            .startDate(start)
            .state(ScheduleState.ENABLED)
            .flexibleTimeWindow(WINDOW)
            .target(target(existing.target(), input))
            .description(existing.description())
            .endDate(existing.endDate())
            .scheduleExpressionTimezone(existing.scheduleExpressionTimezone())
            .kmsKeyArn(existing.kmsKeyArn())
            .actionAfterCompletion(existing.actionAfterCompletionAsString())
            .build();
    return confirm(name, start, input, () -> client.updateSchedule(update).scheduleArn());
  }

  public void remove(UUID source) {
    var request =
        DeleteScheduleRequest.builder().name("collect-" + source).groupName(group).build();
    try {
      client.deleteSchedule(request);
    } catch (ResourceNotFoundException absent) {
      // 직전 삭제 응답을 잃어 재시도해도 원하는 상태다.
    }
  }

  private Target target(Target previous, JsonNode input) {
    return (previous == null ? Target.builder() : previous.toBuilder())
        .arn(queueArn)
        .roleArn(roleArn)
        .input(json.writeValueAsString(input))
        .retryPolicy(retry)
        .build();
  }

  private GetScheduleResponse find(String name) {
    try {
      return client.getSchedule(GetScheduleRequest.builder().name(name).groupName(group).build());
    } catch (ResourceNotFoundException absent) {
      return null;
    }
  }

  private String confirm(String name, Instant start, JsonNode input, Supplier<String> write) {
    RuntimeException failure = null;
    try {
      String arn = write.get();
      if (arn != null && !arn.isBlank()) return arn;
    } catch (RuntimeException uncertain) {
      failure = uncertain;
    }
    var actual = find(name);
    if (matches(actual, name, start, input)) return actual.arn();
    throw new IllegalStateException("Schedule change was not confirmed", failure);
  }

  private boolean matches(GetScheduleResponse actual, String name, Instant start, JsonNode input) {
    if (actual == null
        || actual.arn() == null
        || actual.arn().isBlank()
        || (actual.name() != null && !name.equals(actual.name()))
        || (actual.groupName() != null && !group.equals(actual.groupName()))
        || actual.state() != ScheduleState.ENABLED
        || !INTERVAL.equals(actual.scheduleExpression())
        || !sameStart(start, actual.startDate())
        || !WINDOW.equals(actual.flexibleTimeWindow())) return false;
    var target = actual.target();
    if (target == null
        || !queueArn.equals(target.arn())
        || !roleArn.equals(target.roleArn())
        || !retry.equals(target.retryPolicy())
        || target.input() == null) return false;
    try {
      return input.equals(json.readTree(target.input()));
    } catch (JacksonException malformed) {
      return false;
    }
  }

  private static boolean sameStart(Instant expected, Instant actual) {
    return expected.equals(actual)
        || (actual != null
            && expected.isBefore(Instant.now())
            && actual.isAfter(expected)
            && actual.getNano() == expected.getNano()
            && (actual.getEpochSecond() - expected.getEpochSecond()) % 43200 == 0);
  }
}
