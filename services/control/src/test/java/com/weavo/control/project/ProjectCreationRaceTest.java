package com.weavo.control.project;

import static org.assertj.core.api.Assertions.assertThat;

import com.weavo.control.project.application.ProjectCreationService;
import com.weavo.control.project.application.ProjectCreationService.Settings;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
class ProjectCreationRaceTest {
  @Autowired ProjectCreationService projects;
  @Autowired JdbcClient db;
  @Autowired TransactionTemplate transactions;

  @Test
  void concurrentRequestsCommitOneProjectAndItsSources() throws Exception {
    var owner = UUID.randomUUID();
    var key = UUID.randomUUID();
    var settings =
        new Settings("공지", "학교 공지", List.of("https://a.example", "https://b.example"), true);
    var start = new CyclicBarrier(2);
    Callable<UUID> request =
        () -> {
          start.await(10, TimeUnit.SECONDS);
          return projects.create(owner, key, settings).orElseThrow();
        };
    try (var pool = Executors.newFixedThreadPool(2)) {
      var first = pool.submit(request);
      var second = pool.submit(request);
      assertThat(first.get(15, TimeUnit.SECONDS)).isEqualTo(second.get(15, TimeUnit.SECONDS));
      assertThat(
              db.sql("SELECT count(*) FROM project WHERE owner_id=?")
                  .param(owner)
                  .query(Integer.class)
                  .single())
          .isOne();
      assertThat(
              db.sql(
                      "SELECT count(*) FROM project_source JOIN project USING(project_id) WHERE owner_id=?")
                  .param(owner)
                  .query(Integer.class)
                  .single())
          .isEqualTo(2);
    } finally {
      transactions.executeWithoutResult(tx -> {
        db.sql(
                "DELETE FROM project_source WHERE project_id IN (SELECT project_id FROM project WHERE owner_id=?)")
            .param(owner)
            .update();
        db.sql("DELETE FROM project_creation WHERE owner_id=?").param(owner).update();
        db.sql("DELETE FROM project WHERE owner_id=?").param(owner).update();
      });
    }
  }
}
