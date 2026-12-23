package com.weavo.control.job.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public record JobDetails(
    UUID jobId,
    String jobType,
    String status,
    Instant createdAt,
    List<Source> sources,
    Change changeResult) {
  public record Source(
      UUID projectSourceId,
      String status,
      JsonNode error,
      Instant lastSuccessAt,
      Instant nextScheduledAt,
      Long durationMs,
      Integer listItemCount,
      Integer normalExtractedRecordCount) {}

  public record Change(
      String kind, String state, Integer activeSchemaVersion, boolean deletionHeld) {}
}
