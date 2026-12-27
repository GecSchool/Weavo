package com.weavo.control.collection.infrastructure;

import com.weavo.control.collection.application.SourceSchedules;
import java.net.URI;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.scheduler.SchedulerClient;
import software.amazon.awssdk.services.scheduler.SchedulerClientBuilder;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "weavo.scheduler.enabled", havingValue = "true")
@EnableScheduling
public class ScheduleConfiguration {
  private SchedulerClientBuilder client() {
    return SchedulerClient.builder()
        .overrideConfiguration(o -> o.apiCallTimeout(Duration.ofSeconds(8)));
  }

  @Bean
  @Profile("local")
  SchedulerClient localSchedulerClient(
      @Value("${weavo.aws.endpoint}") URI endpoint, @Value("${weavo.aws.region}") String region) {
    return client()
        .endpointOverride(endpoint)
        .region(Region.of(region))
        .credentialsProvider(
            StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
        .build();
  }

  @Bean
  @Profile("!local & !test")
  SchedulerClient schedulerClient() {
    return client().build();
  }

  @Bean
  SourceSchedules sourceSchedules(
      JdbcClient db,
      TransactionTemplate tx,
      SchedulerClient scheduler,
      ObjectMapper json,
      @Value("${weavo.scheduler.group:${WEAVO_SCHEDULE_GROUP:source-collections}}") String group,
      @Value("${weavo.scheduler.queue-arn:${WEAVO_SCHEDULE_QUEUE_ARN:}}") String queue,
      @Value("${weavo.scheduler.role-arn:${WEAVO_SCHEDULE_ROLE_ARN:}}") String role,
      @Value("${weavo.scheduler.max-retries:3}") int retries,
      @Value("${weavo.scheduler.max-event-age-seconds:3600}") int age) {
    if (group.isBlank()
        || queue.isBlank()
        || role.isBlank()
        || retries < 0
        || retries > 185
        || age < 60
        || age > 86400)
      throw new IllegalArgumentException("Invalid scheduler target or retry policy");
    return new SourceSchedules(
        db, tx, new SourceScheduler(scheduler, json, group, queue, role, retries, age));
  }

  @Bean
  ScheduleWorker scheduleWorker(SourceSchedules schedules) {
    return new ScheduleWorker(schedules);
  }
}
