package com.weavo.control.project.infrastructure;

import com.weavo.control.project.domain.Project;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.Repository;

public interface ProjectRepository extends Repository<Project, UUID> {
  interface AccessInfo {
    UUID getOwnerId();

    String getStatus();
  }

  Optional<AccessInfo> findAccessByProjectId(UUID projectId);

  Optional<Project> findByProjectIdAndOwnerId(UUID projectId, UUID ownerId);
}
