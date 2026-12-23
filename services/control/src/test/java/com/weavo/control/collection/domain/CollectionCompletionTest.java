package com.weavo.control.collection.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.weavo.testing.Messages;
import com.weavo.worker.infrastructure.messaging.ContractViolationException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class CollectionCompletionTest {
  private final ObjectNode event = Messages.example("collection.completed");
  private final ObjectNode data = (ObjectNode) event.get("payload");
  private final ArrayNode rows = (ArrayNode) data.get("project_results");
  private final ObjectNode link = (ObjectNode) rows.get(0);
  private final String bucket = data.get("snapshot_ref").get("bucket").stringValue();

  @Test
  void manifestMustBelongToThisBucketJobAndAttempt() {
    assertThat(CollectionCompletion.parse(event, bucket).results()).hasSize(1);
    assertThatThrownBy(() -> CollectionCompletion.parse(event, "another-bucket"))
        .isInstanceOf(ContractViolationException.class);
    data.put("attempt_id", UUID.randomUUID().toString());
    rejected();
  }

  @Test
  void duplicateConnectionCannotReceiveTwoIngestionJobs() {
    rows.add(link.deepCopy());
    rejected();
  }

  @Test
  void canIngestRequiresMeasuredNonzeroRecordsAndManifest() {
    link.putNull("normal_extracted_record_count");
    rejected();
    link.put("normal_extracted_record_count", 0);
    rejected();
    link.put("normal_extracted_record_count", 1);
    data.putNull("snapshot_ref");
    rejected();
  }

  @Test
  void failedUnmeasuredCollectionDoesNotInventCounts() {
    data.put("status", "FAILED")
        .put("stop_reason", "TECHNICAL_FAILURE")
        .putNull("snapshot_ref")
        .putNull("list_item_count");
    var error = data.putObject("error");
    error.put("code", "TECHNICAL_FAILURE").put("message", "수집 실패").putObject("details");
    link.put("status", "FAILED").put("can_ingest", false).putNull("normal_extracted_record_count");
    link.set("error", error);
    var completion = CollectionCompletion.parse(event, bucket);
    assertThat(completion.listCount()).isNull();
    assertThat(
            completion
                .results()
                .values()
                .iterator()
                .next()
                .get("normal_extracted_record_count")
                .isNull())
        .isTrue();
  }

  private void rejected() {
    assertThatThrownBy(() -> CollectionCompletion.parse(event, bucket))
        .isInstanceOf(ContractViolationException.class);
  }
}
