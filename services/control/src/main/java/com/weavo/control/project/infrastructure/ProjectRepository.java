package com.weavo.control.project.infrastructure;

import com.weavo.control.project.domain.Project;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.Repository;

public interface ProjectRepository extends Repository<Project, UUID> {
  Optional<Project> findByProjectIdAndOwnerId(UUID projectId, UUID ownerId);
}
