package com.weavo.crawler.collection.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.weavo.testing.Messages;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DocumentedMessageTest {
  private final ContractJson codec = new ContractJson();

  @Test
  void readsDocumentedCommandAndRejectsMissingIdentity() {
    var request = Messages.example("collection.execute");
    var decoded = codec.readCommand(request.toString());
    assertThat(decoded.payload()).isEqualTo(request.get("payload"));
    request.remove("job_id");
    assertThatThrownBy(() -> codec.readCommand(request.toString()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "collection.completed",
        "collection-completed-null-skips",
        "job.issue.detected",
        "collection-empty-list",
        "collection-empty-extraction-null-skips"
      })
  void roundTripsResultsWithTheSameJobAndAttempt(String example) {
    var command = Messages.example("collection.execute");
    var raw = Messages.example(example);
    var result = codec.readEvent(raw.toString());
    assertThat(result.jobId()).isEqualTo(command.path("job_id").stringValue());
    assertThat(codec.readEvent(codec.writeEvent(result))).isEqualTo(result);
    var payload = (tools.jackson.databind.node.ObjectNode) raw.get("payload");
    payload.remove("attempt_id");
    assertThatThrownBy(() -> codec.readEvent(raw.toString()))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
