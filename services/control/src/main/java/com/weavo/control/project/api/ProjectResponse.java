package com.weavo.control.project.api;

import com.weavo.control.project.application.ProjectDetails;
import java.util.List;
import java.util.UUID;

record ProjectResponse(
    UUID projectId,
    String name,
    String purpose,
    boolean emailEnabled,
    String status,
    UUID currentAnalysisId,
    UUID currentJobId,
    List<ProjectDetails.Source> sources) {
  static ProjectResponse from(ProjectDetails details) {
    var project = details.project();
    return new ProjectResponse(
        project.id(),
        project.name(),
        project.purpose(),
        project.emailEnabled(),
        project.status(),
        project.currentAnalysisId(),
        project.currentJobId(),
        details.sources());
  }
}
