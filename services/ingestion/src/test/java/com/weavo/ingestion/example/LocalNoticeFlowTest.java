package com.weavo.ingestion.example;

import static com.weavo.ingestion.example.NoticeFixtures.BUCKET;
import static com.weavo.ingestion.example.NoticeFixtures.EXPECTED;
import static com.weavo.ingestion.example.NoticeFixtures.FOLDER;
import static com.weavo.ingestion.example.NoticeFixtures.file;
import static org.assertj.core.api.Assertions.assertThat;

import com.weavo.extraction.infrastructure.IsolatedParserClient;
import com.weavo.worker.infrastructure.LocalAwsConfiguration;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("local-flow")
class LocalNoticeFlowTest {
  private final String name = "weavo-notices-" + UUID.randomUUID();

  @Test
  void consumesFixtureFromTemporaryQueueAndParsesSelectedHtml() {
    var parser =
        new IsolatedParserClient(
            URI.create(System.getenv().getOrDefault("WEAVO_PARSER_URL", "http://127.0.0.1:8095")),
            System.getenv("WEAVO_PARSER_TOKEN"));
    var aws = new LocalAwsConfiguration(URI.create("http://localhost:4566"), "ap-northeast-2");
    try (var sqs = aws.sqsClient();
        var s3 = aws.s3Client()) {
      String queue = sqs.createQueue(r -> r.queueName(name)).queueUrl();
      try {
        exercise(sqs, queue, s3, parser);
      } finally {
        sqs.deleteQueue(r -> r.queueUrl(queue));
      }
    }
  }

  private void exercise(SqsClient sqs, String queue, S3Client s3, IsolatedParserClient parser) {
    var files =
        Map.of(
            FOLDER + "manifest.json",
            file("manifest.json").replace(BUCKET, name),
            FOLDER + "lists/list-0001.html",
            file("list-0001.html"),
            FOLDER + "details/detail-0001.html",
            file("detail-0001.html"));
    s3.createBucket(r -> r.bucket(name));
    try {
      files.forEach((key, content) ->
          s3.putObject(r -> r.bucket(name).key(key), RequestBody.fromString(content)));
      var envelope =
          JsonMapper.shared()
              .readValue(file("command.json").replace(BUCKET, name), ObjectNode.class);
      var now = Instant.now();
      envelope.put("requested_at", now.toString());
      envelope.put("expires_at", now.plusSeconds(300).toString());
      sqs.sendMessage(r -> r.queueUrl(queue).messageBody(envelope.toString()));
      var messages =
          sqs.receiveMessage(r -> r.queueUrl(queue).waitTimeSeconds(5).maxNumberOfMessages(1))
              .messages();
      assertThat(messages).hasSize(1);
      var message = messages.getFirst();
      var reader =
          new NoticeSnapshotExample(
              name,
              key -> s3.getObjectAsBytes(r -> r.bucket(name).key(key)).asUtf8String(),
              (code, values) -> parser.parse(code, values, () -> {}, () -> Duration.ofSeconds(10)));
      assertThat(reader.read(message.body())).containsExactly(EXPECTED);
      sqs.deleteMessage(r -> r.queueUrl(queue).receiptHandle(message.receiptHandle()));
    } finally {
      files.keySet().forEach(key -> s3.deleteObject(r -> r.bucket(name).key(key)));
      s3.deleteBucket(r -> r.bucket(name));
    }
  }
}
