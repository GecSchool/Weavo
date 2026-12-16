package com.weavo.testing;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class StorageExamplesTest {
  @Test
  void checksSampleAndIntermediateOwnersAgainstTheAnalysisResult() {
    var event = Messages.example("analysis.completed");
    var payload = event.path("payload");
    var source = payload.path("source_results").get(0);
    var intermediate = StorageExamples.intermediate();
    assertThat(intermediate.get("job_id")).isEqualTo(event.get("job_id"));
    assertThat(intermediate.get("analysis_id")).isEqualTo(payload.get("analysis_id"));
    assertThat(intermediate.get("project_source_id")).isEqualTo(source.get("project_source_id"));
    assertThat(source.get("intermediate_ref"))
        .isEqualTo(payload.at("/candidate/candidate_mappings/0/intermediate_ref"));
    assertThat(StorageExamples.samples())
        .isNotEmpty()
        .allSatisfy(sample -> {
          for (String field : List.of("analysis_id", "revision", "project_id"))
            assertThat(sample.get(field)).isEqualTo(payload.get(field));
          assertThat(sample.get("project_source_id")).isEqualTo(source.get("project_source_id"));
          assertThat(sample.at("/samples/0/fields/0/field_id"))
              .isEqualTo(payload.at("/candidate/schema/fields/0/field_id"));
        });
  }

  @Test
  void bindsManifestListAndDetailToTheSameCollectionAttempt() {
    var event = Messages.example("collection.completed");
    var manifest = StorageExamples.manifest();
    assertThat(manifest.get("collection_job_id")).isEqualTo(event.get("job_id"));
    for (String field : List.of("attempt_id", "source_id", "navigation_revision"))
      assertThat(manifest.get(field)).isEqualTo(event.get("payload").get(field));
    String prefix =
        "collections/"
            + event.get("job_id").stringValue()
            + "/attempts/"
            + manifest.get("attempt_id").stringValue()
            + "/";
    assertThat(manifest.at("/list_snapshots/0/object_ref/key").stringValue())
        .startsWith(prefix + "lists/");
    assertThat(manifest.at("/list_snapshots/0/items/0/details/0/object_ref/key").stringValue())
        .startsWith(prefix + "details/");
  }

  @Test
  void keepsFailureValuesOutOfTheReferenceAndExpiresThemAfterSevenDays() {
    var evidence = StorageExamples.failureReferences().at("/failure_evidence/0");
    var sidecar = StorageExamples.failure();
    assertThat(evidence.has("raw_values")).isFalse();
    assertThat(sidecar.hasNonNull("raw_values")).isTrue();
    var path =
        "failures/"
            + sidecar.get("reporting_service").stringValue()
            + "/"
            + sidecar.get("job_id").stringValue()
            + "/"
            + sidecar.get("attempt_id").stringValue()
            + "/"
            + evidence.get("project_source_id").stringValue()
            + "/"
            + evidence.get("field_id").stringValue()
            + "/"
            + sidecar.get("failure_index").intValue()
            + ".json";
    assertThat(evidence.at("/ref/key").stringValue()).isEqualTo(path);
    assertThat(Instant.parse(evidence.get("expires_at").stringValue()))
        .isEqualTo(
            Instant.parse(sidecar.get("observed_at").stringValue()).plus(Duration.ofDays(7)));
  }
}
