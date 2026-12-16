package com.weavo.testing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class MessagesTest {
  static Stream<String> names() {
    return Stream.of(
            Messages.COMMANDS.stream(),
            Messages.RESULTS.stream(),
            Stream.of("collection.schedule.triggered"),
            Messages.VARIANTS.keySet().stream())
        .flatMap(s -> s);
  }

  @ParameterizedTest
  @MethodSource("names")
  void loadsADetachedEnvelope(String name) {
    var first = Messages.example(name);
    var type = Messages.VARIANTS.getOrDefault(name, name);
    assertThat(first.path("format_version").intValue()).isEqualTo(1);
    assertThat(
            first
                .path(Messages.COMMANDS.contains(type) ? "command_type" : "event_type")
                .stringValue())
        .isEqualTo(type);
    assertThat(first.path("payload").isObject()).isTrue();
    assertThat(first.hasNonNull("job_id")).isEqualTo(!type.equals("collection.schedule.triggered"));
    assertThat(first.hasNonNull("event_id")).isEqualTo(Messages.RESULTS.contains(type));
    first.remove("payload");
    assertThat(Messages.example(name).has("payload")).isTrue();
  }

  @Test
  void preservesSnapshotAcrossCollectionAndIngestion() {
    var result = Messages.example("collection.completed");
    var command = Messages.example("ingestion.execute");
    assertThat(command.get("parent_job_id")).isEqualTo(result.get("job_id"));
    assertThat(result.at("/payload/snapshot_ref/key").stringValue())
        .isEqualTo(
            "collections/"
                + result.path("job_id").stringValue()
                + "/attempts/"
                + result.at("/payload/attempt_id").stringValue()
                + "/manifest.json");
    assertThat(command.at("/payload/snapshot_ref")).isEqualTo(result.at("/payload/snapshot_ref"));
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.CsvSource({
    "analysis.execute,analysis.completed",
    "collection.execute,collection.completed",
    "collection.execute,collection-empty-list",
    "ingestion.execute,ingestion.completed",
    "schema.prepare,schema.prepared",
    "dataset.apply,dataset.applied",
    "dataset-end-change,dataset-end-result",
    "dataset-update-sources,dataset-update-sources-result",
    "dataset-set-connector-active,dataset-set-connector-active-result",
    "dataset-update-metadata,dataset-update-metadata-result",
    "project-data.delete,project-data.deleted"
  })
  void linksResultsToTheRequest(String commandName, String resultName) {
    var command = Messages.example(commandName);
    var result = Messages.resultFor(command, resultName);
    assertThat(result.get("job_id")).isEqualTo(command.get("job_id"));
    assertThat(result.hasNonNull("event_id")).isTrue();
    for (var field :
        java.util.List.of(
            "analysis_id", "project_id", "change_job_id", "source_id", "project_source_id")) {
      if (command.get("payload").has(field))
        assertThat(result.get("payload").get(field)).isEqualTo(command.get("payload").get(field));
    }
  }

  @Test
  void refusesAnUnrelatedResultType() {
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> Messages.resultFor(Messages.example("schema.prepare"), "ingestion.completed"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
