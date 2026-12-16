package com.weavo.control.project.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.test.context.jdbc.Sql;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Sql("/project.sql")
class ProjectRepositoryTest {
  @Test
  void scopesQueriesToOwner(@Autowired ProjectRepository repository) {
    var projectId = UUID.fromString("71c46a95-e328-47a5-92e7-a9018e5a5de6");
    var ownerId = UUID.fromString("fbc389d7-9e3a-4fd3-a2f2-6b120be15dbe");
    assertThat(repository.findByProjectIdAndOwnerId(projectId, ownerId)).isPresent();
    assertThat(repository.findByProjectIdAndOwnerId(projectId, UUID.randomUUID())).isEmpty();
  }
}
