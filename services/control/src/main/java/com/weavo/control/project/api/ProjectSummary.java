package com.weavo.control.project.api;

import com.weavo.control.project.domain.Project;
import java.util.UUID;

sealed interface ProjectSummary {
  record Visible(
      UUID projectId,
      String name,
      String purpose,
      boolean emailEnabled,
      String status,
      UUID currentAnalysisId,
      UUID currentJobId)
      implements ProjectSummary {}

  record Deletion(UUID projectId, String name, String status) implements ProjectSummary {}

  static ProjectSummary from(Project project) {
    if (!Project.isAccessible(project.status())) {
      return new Deletion(project.id(), project.name(), project.status());
    }
    return new Visible(
        project.id(),
        project.name(),
        project.purpose(),
        project.emailEnabled(),
        project.status(),
        project.currentAnalysisId(),
        project.currentJobId());
  }
}
