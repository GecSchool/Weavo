package com.weavo.control.collection.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static software.amazon.awssdk.services.sqs.model.QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES;
import static software.amazon.awssdk.services.sqs.model.QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE;

import com.weavo.control.collection.application.CollectionSlots;
import com.weavo.testing.Messages;
import com.weavo.worker.infrastructure.LocalAwsConfiguration;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.services.sqs.SqsClient;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest
@EnabledIfEnvironmentVariable(
    named = "WEAVO_QUEUE_TEST_AWS",
    matches = "http://127[.]0[.]0[.]1:4566")
class LocalScheduleSignalTest {
  @Autowired JdbcClient db;
  @Autowired TransactionTemplate transactions;
  @Autowired CollectionSlots slots;
  @Autowired ObjectMapper json;

  private final UUID source = UUID.randomUUID();
  private final UUID project = UUID.randomUUID();

  @Test
  void acknowledgesBothDeliveriesAndPersistsOnePendingSlot() {
    var endpoint = URI.create(System.getenv("WEAVO_QUEUE_TEST_AWS"));
    var name = "weavo-schedule-test-" + source;
    var signal = Messages.example("collection.schedule.triggered");
    var payload = (ObjectNode) signal.get("payload");
    payload.put("source_id", source.toString());
    var scheduled = Timestamp.from(Instant.parse(payload.get("scheduled_at").stringValue()));
    try (var sqs = new LocalAwsConfiguration(endpoint, "ap-northeast-2").sqsClient()) {
      var listener = new ScheduleSignalListener(sqs, name, json, slots);
      var url = sqs.createQueue(r -> r.queueName(name)).queueUrl();
      try {
        seed();
        for (int delivery = 1; delivery <= 2; delivery++) {
          sqs.sendMessage(r -> r.queueUrl(url).messageBody(signal.toString()));
          awaitQueue(sqs, url, delivery, 1);
          listener.receiveBatch();
          awaitQueue(sqs, url, delivery, 0);
          assertThat(
                  db.sql(
                          """
                          SELECT scheduled_at=? AND NOT ignored AND collection_job_id IS NULL
                          FROM collection_schedule_slot WHERE source_id=?
                          """)
                      .params(scheduled, source)
                      .query(Boolean.class)
                      .list())
              .as("정기 신호 %d회 전달 후 대기 슬롯", delivery)
              .containsExactly(true);
        }
      } finally {
        listener.stop();
        sqs.deleteQueue(r -> r.queueUrl(url));
      }
    } finally {
      cleanup();
    }
  }

  private static void awaitQueue(SqsClient sqs, String url, int delivery, int visible) {
    // 처리 중인 메시지도 확인해야 가시성 제한으로 잠시 숨겨진 메시지를 삭제로 오인하지 않는다.
    await("정기 신호 " + delivery + "회 전달, 대기 메시지 " + visible + "건")
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          var counts =
              sqs.getQueueAttributes(r ->
                      r.queueUrl(url)
                          .attributeNames(
                              APPROXIMATE_NUMBER_OF_MESSAGES,
                              APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE))
                  .attributes();
          assertThat(counts)
              .containsEntry(APPROXIMATE_NUMBER_OF_MESSAGES, Integer.toString(visible))
              .containsEntry(APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE, "0");
        });
  }

  private void seed() {
    transactions.executeWithoutResult(tx -> {
      db.sql(
              """
              INSERT INTO project(project_id,owner_id,name,collection_purpose,email_enabled,status)
              VALUES(?,?,'schedule','test',false,'ACTIVE')
              """)
          .params(project, UUID.randomUUID())
          .update();
      db.sql(
              """
              INSERT INTO shared_source(source_id,list_url,navigation_revision,list_navigation_rules,status)
              VALUES(?,'https://example.org',1,'{}','ACTIVE')
              """)
          .param(source)
          .update();
      db.sql(
              """
              INSERT INTO project_source(project_source_id,project_id,source_id,submitted_list_url,status)
              VALUES(?,?,?,'https://example.org','ACTIVE')
              """)
          .params(UUID.randomUUID(), project, source)
          .update();
    });
  }

  private void cleanup() {
    transactions.executeWithoutResult(tx -> {
      db.sql("DELETE FROM collection_schedule_slot WHERE source_id=?").param(source).update();
      db.sql("DELETE FROM project_source WHERE project_id=?").param(project).update();
      db.sql("DELETE FROM shared_source WHERE source_id=?").param(source).update();
      db.sql("DELETE FROM project WHERE project_id=?").param(project).update();
    });
  }
}
