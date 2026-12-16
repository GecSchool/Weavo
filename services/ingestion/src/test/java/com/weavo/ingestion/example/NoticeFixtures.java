package com.weavo.ingestion.example;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

final class NoticeFixtures {
  static final String BUCKET = "capstone-artifacts";
  static final String FOLDER =
      "collections/6a2f36b6-0524-4bdb-b66a-c6cf27aafdfc/attempts/43f5b110-f193-4157-91f2-1a16b8fb70d6/";
  static final NoticeSnapshotExample.Notice EXPECTED =
      new NoticeSnapshotExample.Notice("수강신청 안내", "신청은 월요일부터 가능합니다.");

  private NoticeFixtures() {}

  static String file(String name) {
    try (var input =
        Objects.requireNonNull(NoticeFixtures.class.getResourceAsStream("/notices/" + name))) {
      return new String(input.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException failure) {
      throw new UncheckedIOException(failure);
    }
  }
}
