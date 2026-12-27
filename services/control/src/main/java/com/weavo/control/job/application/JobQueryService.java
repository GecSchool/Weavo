package com.weavo.control.job.application;

import com.weavo.control.job.infrastructure.JobQuery;
import com.weavo.control.project.infrastructure.ProjectRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class JobQueryService {
  private final ProjectRepository projects;
  private final JobQuery jobs;

  public JobQueryService(ProjectRepository projects, JobQuery jobs) {
    this.projects = projects;
    this.jobs = jobs;
  }

  public Optional<List<JobDetails>> list(UUID project, UUID link, UUID userId) {
    if (!accessible(project, userId) || (link != null && !jobs.belongsTo(project, link))) {
      return Optional.empty();
    }
    return Optional.of(jobs.list(project, link));
  }

  public Optional<JobDetails> find(UUID project, UUID job, UUID userId) {
    if (!accessible(project, userId)) return Optional.empty();
    return jobs.find(project, job);
  }

  private boolean accessible(UUID project, UUID userId) {
    return projects
        .findByProjectIdAndOwnerId(project, userId)
        .filter(owned -> owned.isAccessibleBy(userId))
        .isPresent();
  }
}
