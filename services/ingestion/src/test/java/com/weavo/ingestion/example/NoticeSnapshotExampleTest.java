package com.weavo.ingestion.example;

import static com.weavo.ingestion.example.NoticeFixtures.BUCKET;
import static com.weavo.ingestion.example.NoticeFixtures.EXPECTED;
import static com.weavo.ingestion.example.NoticeFixtures.FOLDER;
import static com.weavo.ingestion.example.NoticeFixtures.file;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.weavo.extraction.JavaFieldParser;
import com.weavo.worker.infrastructure.messaging.ContractViolationException;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NoticeSnapshotExampleTest {
  private final String command = file("command.json");
  private final String manifest = file("manifest.json");

  @Test
  void linksListAndDetailByParticipantAndField() {
    assertThat(reader(manifest).read(command)).containsExactly(EXPECTED);
  }

  @Test
  void excludesFailedProjectBeforeParsing() {
    var failed =
        manifest.replace(
            "\"item_index\": 0",
            "\"item_index\": 0, \"failed_project_source_ids\":[\"95f7d7de-ec00-4fbe-b430-fa3a79763c18\"]");
    assertThat(reader(failed).read(command)).isEmpty();
  }

  @Test
  void rejectsWrongCommandAndStorageLocation() {
    var reader = reader(manifest);
    assertThatThrownBy(
            () -> reader.read(command.replace("ingestion.execute", "collection.execute")))
        .isInstanceOf(ContractViolationException.class);
    assertThatThrownBy(() -> reader.read(command.replace(BUCKET, "another-bucket")))
        .isInstanceOf(ContractViolationException.class);
    assertThatThrownBy(() -> reader.read(command.replaceFirst("6a2f36b6", "6a2f36b7")))
        .isInstanceOf(ContractViolationException.class);
  }

  @Test
  void rejectsForeignAttemptsAndMissingConsumers() {
    var foreign =
        manifest.replace(
            "43f5b110-f193-4157-91f2-1a16b8fb70d6/details/",
            "43f5b110-f193-4157-91f2-1a16b8fb70d7/details/");
    assertThatThrownBy(() -> reader(foreign).read(command))
        .isInstanceOf(ContractViolationException.class);
    assertThatThrownBy(() -> reader(manifest.replace("f1109132", "f1109133")).read(command))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Missing detail");
  }

  private NoticeSnapshotExample reader(String sample) {
    var objects =
        Map.of(
            FOLDER + "manifest.json",
            sample,
            FOLDER + "lists/list-0001.html",
            file("list-0001.html"),
            FOLDER + "details/detail-0001.html",
            file("detail-0001.html"));
    return new NoticeSnapshotExample(
        BUCKET,
        objects::get,
        (code, values) -> {
          assertThat(values).containsExactly("[공지] 수강신청 안내");
          return new JavaFieldParser.Result("수강신청 안내", null);
        });
  }
}
