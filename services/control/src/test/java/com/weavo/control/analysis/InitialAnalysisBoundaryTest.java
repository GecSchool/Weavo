package com.weavo.control.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import com.weavo.control.analysis.application.InitialAnalysisService;
import com.weavo.control.analysis.application.InitialAnalysisService.Accepted;
import com.weavo.control.analysis.application.InitialAnalysisService.Rejection;
import com.weavo.control.project.application.ProjectCreationService;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class InitialAnalysisBoundaryTest {
  @Autowired InitialAnalysisService analyses;
  @Autowired ProjectCreationService projects;
  @Autowired JdbcClient db;

  private UUID create(UUID owner) {
    return projects
        .create(
            owner,
            UUID.randomUUID(),
            new ProjectCreationService.Settings(
                "공지", "학교 소식", List.of("https://school.example"), false))
        .orElseThrow();
  }

  private UUID source(UUID project) {
    return db.sql("SELECT project_source_id FROM project_source WHERE project_id=?")
        .param(project)
        .query(UUID.class)
        .single();
  }

  @Test
  void rejectsForeignSourceOwnerAndDeletingProjectWithoutCreatingAnalysis() {
    var owner = UUID.randomUUID();
    var project = create(owner);
    var other = UUID.randomUUID();
    var foreign = create(other);
    var ids = Set.of(source(project));
    assertThat(analyses.start(other, project, ids)).isEqualTo(Rejection.PROJECT_NOT_FOUND);
    assertThat(analyses.start(owner, project, Set.of(source(foreign))))
        .isEqualTo(Rejection.INVALID_SOURCES);
    db.sql("UPDATE project SET status='DELETING' WHERE project_id=?").param(project).update();
    assertThat(analyses.start(owner, project, ids)).isEqualTo(Rejection.PROJECT_NOT_FOUND);
    assertThat(
            db.sql("SELECT count(*) FROM analysis WHERE project_id=?")
                .param(project)
                .query(Integer.class)
                .single())
        .isZero();
  }

  @Test
  void returnsNewIdsAfterLedgerExpiresAndPreservesOldAnalysis() {
    var owner = UUID.randomUUID();
    var project = create(owner);
    var ids = Set.of(source(project));
    var previous = (Accepted) analyses.start(owner, project, ids);
    db.sql("UPDATE job SET status='FAILED',completed_at=now() WHERE job_id=?")
        .param(previous.jobId())
        .update();
    var next = (Accepted) analyses.start(owner, project, ids);
    assertThat(next.analysisId()).isNotEqualTo(previous.analysisId());
    assertThat(next.jobId()).isNotEqualTo(previous.jobId());
    assertThat(
            db.sql("SELECT status FROM analysis WHERE analysis_id=?")
                .param(previous.analysisId())
                .query(String.class)
                .single())
        .isEqualTo("FAILED");
    assertThat(analyses.start(owner, project, ids)).isEqualTo(next);
  }
}
