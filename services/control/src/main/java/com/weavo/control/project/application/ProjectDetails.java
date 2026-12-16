package com.weavo.control.project.application;

import com.weavo.control.project.domain.Project;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ProjectDetails(Project project, List<Source> sources) {
  public record Source(
      UUID projectSourceId,
      String listUrl,
      String status,
      Instant lastSuccessAt,
      Instant nextScheduledAt,
      Long durationMs,
      Integer listItemCount,
      Integer normalExtractedRecordCount,
      Issue currentIssue,
      Recheck currentRecheck) {}

  public record Issue(String code, boolean recheckAllowed) {}

  public record Recheck(UUID jobId, UUID analysisId) {}
}
