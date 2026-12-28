package com.weavo.control.project.application;

import com.weavo.control.project.domain.Project;
import com.weavo.control.project.infrastructure.ProjectRepository;
import com.weavo.control.project.infrastructure.ProjectSourceQuery;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProjectService {
  private final ProjectRepository projects;
  private final ProjectSourceQuery sources;

  public ProjectService(ProjectRepository projects, ProjectSourceQuery sources) {
    this.projects = projects;
    this.sources = sources;
  }

  @Transactional(readOnly = true)
  public List<Project> list(UUID ownerId) {
    return projects.findAllByOwnerIdOrderByProjectId(ownerId);
  }

  @Transactional
  public Optional<ProjectDetails> update(
      UUID projectId, UUID userId, String name, Boolean enabled) {
    return projects
        .findForUpdateByProjectIdAndOwnerId(projectId, userId)
        .filter(project -> project.isAccessibleBy(userId))
        .map(project -> {
          project.updateSettings(name, enabled);
          return new ProjectDetails(project, sources.forProject(project.id()));
        });
  }

  @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
  public Optional<ProjectDetails> find(UUID projectId, UUID userId) {
    return projects
        .findByProjectIdAndOwnerId(projectId, userId)
        .filter(project -> project.isAccessibleBy(userId))
        .map(project -> new ProjectDetails(project, sources.forProject(project.id())));
  }
}
