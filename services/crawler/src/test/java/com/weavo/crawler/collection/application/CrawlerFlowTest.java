package com.weavo.crawler.collection.application;

import com.weavo.crawler.collection.infrastructure.messaging.ContractJson;
import com.weavo.crawler.collection.infrastructure.messaging.Messages.CollectionExecute;
import com.weavo.testing.FlowSuite;
import com.weavo.testing.Messages;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class CrawlerFlowTest {
  @TestFactory
  List<DynamicTest> contractFlows() throws Exception {
    return FlowSuite.tests(
        "crawler",
        Map.of(
            "crawler-full",
            com.weavo.siteaccess.FixedCollectionBrowserTest::initial,
            "crawler-scroll",
            com.weavo.siteaccess.FixedCollectionBrowserTest::scroll,
            "crawler-null-skip",
            com.weavo.siteaccess.HttpListNavigationTest::nullSkip,
            "crawler-mixed",
            com.weavo.siteaccess.HttpListNavigationTest::mixed,
            "crawler-timeout",
            com.weavo.siteaccess.HttpListNavigationTest::timeout,
            "crawler-no-more",
            com.weavo.siteaccess.HttpListNavigationTest::noMore,
            "progress",
            input -> {
              var command = Messages.example("collection.execute");
              var latest = (ArrayNode) command.at("/payload/projects/0/latest_records");
              latest.removeAll();
              var field = command.at("/payload/projects/0/schema/fields/0/field_id").stringValue();
              for (var value : input.path("latest"))
                latest.addObject().putObject("field_values").put(field, value.stringValue());
              var codec = new ContractJson();
              var targets =
                  codec
                      .commandPayload(
                          codec.readCommand(command.toString()), CollectionExecute.class)
                      .projects();
              var progress = new CollectionProgress(targets);
              int count = 0;
              for (var segment : input.path("segments")) {
                for (var item : segment)
                  progress.observe(
                      Map.of(
                          targets.getFirst().projectSourceId(), Map.of(field, item.stringValue())));
                count++;
                if (progress.endSegment()) break;
              }
              return Map.of("segments", count);
            },
            "workerMessage",
            input -> {
              var raw = Messages.example(input.path("message").stringValue());
              var event = new ContractJson().readEvent(raw.toString());
              var payload = event.payload();
              var attempt = payload.path("attempt_id").stringValue();
              var key = "collections/" + event.jobId() + "/attempts/" + attempt + "/manifest.json";
              return Map.of("matches", key.equals(payload.at("/snapshot_ref/key").stringValue()));
            },
            "duration",
            input -> {
              var raw = Messages.example("collection.execute");
              var payload = (ObjectNode) raw.get("payload");
              payload.set("execution_reason", input.get("reason"));
              payload.set("max_duration_seconds", input.get("seconds"));
              var target = (ObjectNode) payload.at("/projects/0");
              target.set("collection_mode", input.get("mode"));
              if (input.path("mode").stringValue().equals("FULL"))
                target.putArray("latest_records");
              try {
                new ContractJson().readCommand(raw.toString());
                return Map.of("accepted", true);
              } catch (IllegalArgumentException invalid) {
                return Map.of("accepted", false);
              }
            }));
  }
}
