package com.weavo.analysis.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.weavo.analysis.job.infrastructure.messaging.Messages.AnalysisExecute;
import com.weavo.analysis.job.infrastructure.messaging.Messages.AnalysisSource;
import com.weavo.analysis.job.infrastructure.messaging.Messages.Candidate;
import com.weavo.analysis.job.infrastructure.messaging.Messages.Schema;
import com.weavo.analysis.joint.application.AnalysisArtifacts;
import com.weavo.worker.application.AttemptContext;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AddSourceAnalysisTest {
  @Test
  void rejectsAnEmptyApprovedSchemaBeforeOpeningTheSource() throws Exception {
    var attempt = mock(AttemptContext.class);
    when(attempt.id()).thenReturn(UUID.randomUUID());
    var add =
        new AddSourceAnalysis(
            (url, purpose, context) -> {
              throw new AssertionError("Do not open a source without an approved schema");
            },
            (input, budget) -> {
              throw new AssertionError("Do not generate a replacement schema");
            },
            new FinalAnalysis(null, null, mock(AnalysisArtifacts.class)));
    var target =
        new AnalysisSource(UUID.randomUUID().toString(), null, "https://source.example/list");
    var current = new Candidate(new Schema(List.of()), List.of(), List.of(), List.of());
    var request =
        new AnalysisExecute(
            UUID.randomUUID().toString(),
            UUID.randomUUID().toString(),
            "ADD_SOURCE",
            2L,
            null,
            30,
            List.of(target),
            current,
            null,
            null,
            null);
    var result = add.execute(UUID.randomUUID().toString(), request, attempt);
    assertThat(result.status()).isEqualTo("FAILED");
    assertThat(result.candidate()).isNull();
    assertThat(result.error().details()).containsEntry("reason", "INVALID_APPROVED_SCHEMA");
  }
}
