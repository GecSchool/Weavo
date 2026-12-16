package com.weavo.testing;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;

@Tag("local-flow")
class LocalTransportIntegrationTest {
  private static final URI ENDPOINT = URI.create("http://127.0.0.1:4566");
  private static final StaticCredentialsProvider TEST =
      StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test"));

  @Test
  void roundTripsMessagesAndRedeliversUnacknowledgedBody() {
    try (var client =
        SqsClient.builder()
            .endpointOverride(ENDPOINT)
            .region(Region.AP_NORTHEAST_2)
            .credentialsProvider(TEST)
            .build()) {
      String queue =
          client.createQueue(r -> r.queueName("weavo-test-" + UUID.randomUUID())).queueUrl();
      try {
        for (String name :
            Stream.concat(
                    Messages.COMMANDS.stream(),
                    Stream.concat(
                        Messages.RESULTS.stream(), Stream.of("collection.schedule.triggered")))
                .sorted()
                .toList()) {
          String body = Messages.example(name).toString();
          client.sendMessage(r -> r.queueUrl(queue).messageBody(body));
          var received = receive(client, queue);
          assertThat(received.body()).isEqualTo(body);
          if (name.equals("collection.completed")) {
            var handle = received.receiptHandle();
            client.changeMessageVisibility(
                r -> r.queueUrl(queue).receiptHandle(handle).visibilityTimeout(0));
            received = receive(client, queue);
            assertThat(received.body()).isEqualTo(body);
          }
          var ack = received.receiptHandle();
          client.deleteMessage(r -> r.queueUrl(queue).receiptHandle(ack));
        }
      } finally {
        client.deleteQueue(r -> r.queueUrl(queue));
      }
    }
  }

  private software.amazon.awssdk.services.sqs.model.Message receive(
      SqsClient client, String queue) {
    return client
        .receiveMessage(r -> r.queueUrl(queue).waitTimeSeconds(3).maxNumberOfMessages(1))
        .messages()
        .getFirst();
  }

  @Test
  void readsExactAttemptKeyThroughSnapshotReference() {
    var ref = Messages.example("collection.completed").at("/payload/snapshot_ref");
    var key = ref.path("key").stringValue();
    var bucket = "weavo-test-" + UUID.randomUUID();
    try (var client =
        S3Client.builder()
            .endpointOverride(ENDPOINT)
            .forcePathStyle(true)
            .region(Region.AP_NORTHEAST_2)
            .credentialsProvider(TEST)
            .build()) {
      client.createBucket(r -> r.bucket(bucket));
      try {
        var marker = StorageExamples.manifest().toString();
        client.putObject(r -> r.bucket(bucket).key(key), RequestBody.fromString(marker));
        var readKey =
            Messages.example("ingestion.execute").at("/payload/snapshot_ref/key").stringValue();
        assertThat(client.getObjectAsBytes(r -> r.bucket(bucket).key(readKey)).asUtf8String())
            .isEqualTo(marker);
      } finally {
        client.deleteObject(r -> r.bucket(bucket).key(key));
        client.deleteBucket(r -> r.bucket(bucket));
      }
    }
  }
}
