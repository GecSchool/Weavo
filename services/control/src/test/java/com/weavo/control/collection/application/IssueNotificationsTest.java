package com.weavo.control.collection.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
class IssueNotificationsTest {
  @Autowired JdbcClient db;
  @Autowired TransactionTemplate transactions;
  @Autowired IssueNotifications unconfigured;
  @Autowired SourceIssues issues;

  private final UUID owner = UUID.randomUUID();
  private final UUID project = UUID.randomUUID();
  private final UUID link = UUID.randomUUID();
  private final UUID issue = UUID.randomUUID();

  @BeforeEach
  void seed() {
    transactions.executeWithoutResult(tx -> {
      db.sql(
              """
              INSERT INTO project(project_id,owner_id,name,collection_purpose,email_enabled,status)
              VALUES(?,?,'test','test',true,'ACTIVE')
              """)
          .params(project, owner)
          .update();
      db.sql(
              """
              INSERT INTO project_source(project_source_id,project_id,submitted_list_url,status)
              VALUES(?,?,'https://example.org','NEEDS_REVIEW')
              """)
          .params(link, project)
          .update();
      db.sql(
              """
              INSERT INTO source_issue(issue_id,project_id,project_source_id,code,recheck_allowed,occurred_at)
              VALUES(?,?,?,'EMPTY_LIST',true,clock_timestamp())
              """)
          .params(issue, project, link)
          .update();
      db.sql("INSERT INTO issue_notification(issue_id) VALUES(?)").param(issue).update();
    });
  }

  @AfterEach
  void clean() {
    transactions.executeWithoutResult(tx -> {
      db.sql("DELETE FROM source_issue WHERE issue_id=?").param(issue).update();
      db.sql("DELETE FROM project_source WHERE project_source_id=?").param(link).update();
      db.sql("DELETE FROM project WHERE project_id=?").param(project).update();
    });
  }

  @Test
  void laterListAndExtractionRecoverIndependently() {
    transactions.executeWithoutResult(tx -> {
      tx.setRollbackOnly();
      var earlier = UUID.randomUUID();
      var next = UUID.randomUUID();
      db.sql(
              """
              INSERT INTO job(job_id,job_type,status,created_at)
              VALUES (?,'COLLECTION','FAILED',clock_timestamp()-interval '1 hour'),
                     (?,'COLLECTION','SUCCEEDED',clock_timestamp())
              """)
          .params(earlier, next)
          .update();
      db.sql(
              """
              INSERT INTO job_project_result(job_id,project_source_id,status,list_item_count)
              VALUES (?,?,'FAILED',0),(?,?,'SUCCEEDED',3)
              """)
          .params(earlier, link, next, link)
          .update();
      db.sql(
              "UPDATE source_issue SET evidence=jsonb_build_object('collection_job_id',CAST(? AS text)) WHERE issue_id=?")
          .params(earlier, issue)
          .update();
      issues.open(earlier, project, link, "EMPTY_EXTRACTION");
      issues.resolveEarlierZeros(earlier, link, true);
      assertThat(unresolved()).containsExactlyInAnyOrder("EMPTY_LIST", "EMPTY_EXTRACTION");
      issues.resolveEarlierZeros(next, link, false);
      assertThat(unresolved()).containsExactly("EMPTY_EXTRACTION");
      issues.resolveEarlierZeros(next, link, true);
      assertThat(unresolved()).isEmpty();
    });
  }

  private java.util.List<String> unresolved() {
    return db.sql("SELECT code FROM source_issue WHERE project_source_id=? AND resolved_at IS NULL")
        .param(link)
        .query(String.class)
        .list();
  }

  @Test
  void skipsMissingProviderAndRechecksEligibilityAtDelivery() {
    assertThat(unconfigured.sendNext()).isFalse();
    var notifications =
        new IssueNotifications(
            db,
            transactions,
            notice -> {
              throw new AssertionError("Ineligible notification was sent");
            },
            2);
    db.sql("UPDATE project SET email_enabled=false WHERE project_id=?").param(project).update();
    assertThat(notifications.sendNext()).isFalse();
    db.sql("UPDATE project SET email_enabled=true,status='DELETING' WHERE project_id=?")
        .param(project)
        .update();
    assertThat(notifications.sendNext()).isFalse();
    db.sql("UPDATE project SET status='ACTIVE' WHERE project_id=?").param(project).update();
    db.sql("UPDATE source_issue SET resolved_at=clock_timestamp() WHERE issue_id=?")
        .param(issue)
        .update();
    assertThat(notifications.sendNext()).isFalse();
    assertThat(pendingAttempts()).isZero();
  }

  @Test
  void ignoresExpiredSenderResponseAndStopsAtRetryLimit() {
    var newer =
        new IssueNotifications(
            db,
            transactions,
            notice -> {
              assertThat(notice.issueId()).isEqualTo(issue);
              throw new IllegalStateException("Provider unavailable");
            },
            2);
    var older =
        new IssueNotifications(
            db,
            transactions,
            notice -> {
              assertThat(isActualTransactionActive()).isFalse();
              assertThat(notice)
                  .isEqualTo(
                      new IssueNotifications.Notice(issue, owner, project, link, "EMPTY_LIST"));
              assertThat(newer.sendNext()).isFalse();
              expireLease();
              assertThat(newer.sendNext()).isTrue();
            },
            2);
    assertThat(older.sendNext()).isTrue();
    assertThat(pendingAttempts()).isEqualTo(2);
    expireLease();
    assertThat(newer.sendNext()).isFalse();
  }

  private void expireLease() {
    db.sql("UPDATE issue_notification SET next_attempt_at=clock_timestamp() WHERE issue_id=?")
        .param(issue)
        .update();
  }

  private int pendingAttempts() {
    return db.sql(
            "SELECT attempts FROM issue_notification WHERE issue_id=? AND delivered_at IS NULL")
        .param(issue)
        .query(Integer.class)
        .single();
  }
}
