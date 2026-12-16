package com.weavo.control.project.application;

import com.weavo.control.access.AccountAccess;
import com.weavo.control.project.domain.Project;
import com.weavo.control.project.infrastructure.ProjectRepository;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

@Service
public class ProjectAccess {
  public enum Principal {
    USER,
    API_KEY
  }

  public enum Scope {
    READ,
    MANAGE
  }

  public enum Decision {
    ALLOWED,
    DENIED,
    UNAVAILABLE
  }

  private final ProjectRepository projects;
  private final AccountAccess accounts;

  public ProjectAccess(ProjectRepository projects, AccountAccess accounts) {
    this.projects = projects;
    this.accounts = accounts;
  }

  public Decision check(UUID id, Principal type, UUID principalId, Scope scope) {
    if (type == Principal.API_KEY && scope != Scope.READ) return Decision.DENIED;
    try {
      var project =
          projects.findAccessByProjectId(id).filter(p -> Project.isAccessible(p.getStatus()));
      if (project.isEmpty()) return Decision.DENIED;
      var owner = project.get().getOwnerId();
      if (type == Principal.USER && !owner.equals(principalId)) return Decision.DENIED;
      return switch (accounts.lookup(owner)) {
        case ACTIVE -> Decision.ALLOWED;
        case BLOCKED -> Decision.DENIED;
        case UNAVAILABLE -> Decision.UNAVAILABLE;
      };
    } catch (DataAccessException unavailable) {
      return Decision.UNAVAILABLE;
    }
  }
}
