package com.weavo.control.project.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.weavo.control.project.infrastructure.ProjectRepository;
import com.weavo.control.project.infrastructure.ProjectSourceQuery;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProjectServiceTest {
  @Test
  void skipsSourceReadsWhenOwnerHasNoMatchingProject() {
    var projects = mock(ProjectRepository.class);
    var sources = mock(ProjectSourceQuery.class);
    var service = new ProjectService(projects, sources);
    assertThat(service.find(UUID.randomUUID(), UUID.randomUUID())).isEmpty();
    verifyNoInteractions(sources);
  }
}
