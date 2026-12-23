package com.weavo.control.collection.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.scheduler.SchedulerClient;
import software.amazon.awssdk.services.scheduler.model.GetScheduleRequest;
import software.amazon.awssdk.services.scheduler.model.GetScheduleResponse;
import software.amazon.awssdk.services.scheduler.model.ResourceNotFoundException;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(
    named = "WEAVO_QUEUE_TEST_AWS",
    matches = "http://127[.]0[.]0[.]1:4566")
class LocalSchedulerTest {
  private static final URI LOCAL = URI.create("http://127.0.0.1:4566");
  private static final String GROUP = "default";
  private static final String ROLE = "arn:aws:iam::000000000000:role/weavo-local-scheduler";
  private final UUID source = UUID.randomUUID();
  private final JsonMapper json = JsonMapper.shared();

  @Test
  void createsReusesUpdatesAndRemovesOneFutureSchedule() {
    var test = StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test"));
    try (var client =
            SchedulerClient.builder()
                .endpointOverride(LOCAL)
                .region(Region.AP_NORTHEAST_2)
                .credentialsProvider(test)
                .build();
        var sqs =
            SqsClient.builder()
                .endpointOverride(LOCAL)
                .region(Region.AP_NORTHEAST_2)
                .credentialsProvider(test)
                .build()) {
      var url = sqs.createQueue(r -> r.queueName("weavo-scheduler-test-" + source)).queueUrl();
      try {
        var queueArn =
            sqs.getQueueAttributes(
                    r -> r.queueUrl(url).attributeNames(QueueAttributeName.QUEUE_ARN))
                .attributes()
                .get(QueueAttributeName.QUEUE_ARN);
        assertThat(queueArn).endsWith(":weavo-scheduler-test-" + source);
        verifySchedule(client, queueArn);
      } finally {
        sqs.deleteQueue(r -> r.queueUrl(url));
      }
    }
  }

  private void verifySchedule(SchedulerClient client, String queueArn) {
    var scheduler = new SourceScheduler(client, json, GROUP, queueArn, ROLE, 2, 600);
    var request = GetScheduleRequest.builder().groupName(GROUP).name("collect-" + source).build();
    var start = Instant.now().truncatedTo(ChronoUnit.MINUTES).plus(2, ChronoUnit.HOURS);
    try {
      var arn = scheduler.ensure(source, start, false);
      var first = client.getSchedule(request);
      assertThat(arn).isNotBlank().isEqualTo(first.arn());
      verifySettings(first, start, queueArn);

      // 등록 응답을 잃어버린 재시도도 기존 일정을 복구한다.
      assertThat(scheduler.ensure(source, start, false)).isEqualTo(arn);
      assertThat(client.getSchedule(request).creationDate()).isEqualTo(first.creationDate());
      var later = start.plus(1, ChronoUnit.HOURS);
      assertThat(scheduler.ensure(source, later, true)).isEqualTo(arn);
      verifySettings(client.getSchedule(request), later, queueArn);

      scheduler.remove(source);
      assertThatThrownBy(() -> client.getSchedule(request))
          .isInstanceOf(ResourceNotFoundException.class);
      scheduler.remove(source);
    } finally {
      try {
        client.deleteSchedule(r -> r.groupName(GROUP).name(request.name()));
      } catch (ResourceNotFoundException alreadyRemoved) {
        // 정상 삭제가 끝났거나 등록 전에 실패했다.
      }
    }
  }

  private void verifySettings(GetScheduleResponse schedule, Instant start, String queueArn) {
    assertThat(schedule.startDate()).isEqualTo(start);
    assertThat(schedule.scheduleExpression()).isEqualTo("rate(12 hours)");
    assertThat(schedule.stateAsString()).isEqualTo("ENABLED");
    assertThat(schedule.flexibleTimeWindow().modeAsString()).isEqualTo("OFF");
    var target = schedule.target();
    assertThat(target.arn()).isEqualTo(queueArn);
    assertThat(target.roleArn()).isEqualTo(ROLE);
    assertThat(target.retryPolicy().maximumRetryAttempts()).isEqualTo(2);
    assertThat(target.retryPolicy().maximumEventAgeInSeconds()).isEqualTo(600);
    var event = json.readTree(target.input());
    assertThat(event.path("format_version").intValue()).isOne();
    assertThat(event.path("event_type").stringValue()).isEqualTo("collection.schedule.triggered");
    assertThat(event.at("/payload/source_id").stringValue()).isEqualTo(source.toString());
    assertThat(event.at("/payload/scheduled_at").stringValue())
        .isEqualTo("<aws.scheduler.scheduled-time>");
  }
}
