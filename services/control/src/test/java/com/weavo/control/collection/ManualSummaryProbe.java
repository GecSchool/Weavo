package com.weavo.control.collection;

import static org.assertj.core.api.Assertions.assertThat;

import com.weavo.control.collection.application.ManualExecution;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

public record ManualSummaryProbe(
    JdbcClient db, TransactionTemplate transactions, ManualExecution execution) {
  private record Outcome(UUID link, String status, Integer count) {}

  public void verify() {
    transactions.executeWithoutResult(tx -> {
      tx.setRollbackOnly();
      var owner = project();
      var other = project();
      var shared = source();
      var second = source();
      var a = link(owner, shared);
      var b = link(owner, second);
      var foreign = link(other, shared);
      var all = job("MANUAL", owner, null, a, b);
      var single = job("MANUAL", owner, null, a);
      var separate = job("MANUAL", other, null, foreign);
      var collection = job("COLLECTION", null, shared, a, foreign);
      var expired = job("COLLECTION", null, second, b);
      execution.joinRunning(shared);
      execution.joinRunning(second);

      // 같은 회차에서 다른 프로젝트는 실패했고, 요청자에게는 APPEND가 남아 있다.
      var append = job("INGESTION", owner, shared, a);
      db.sql("UPDATE job SET parent_job_id=? WHERE job_id=?").params(collection, append).update();
      finish(collection, "PARTIAL");
      db.sql(
              """
              UPDATE job_project_result SET status='SUCCEEDED',can_ingest=true,
                normal_extracted_record_count=7,ingestion_job_id=?
              WHERE job_id=? AND project_source_id=?
              """)
          .params(append, collection, a)
          .update();
      db.sql("UPDATE job_project_result SET status='FAILED' WHERE job_id=? AND project_source_id=?")
          .params(collection, foreign)
          .update();
      execution.refresh(collection);
      assertThat(status(separate)).isEqualTo("FAILED");

      // 발행 만료로 워커의 출처 결과는 QUEUED에 머물러도 이 출처의 요청은 실패다.
      finish(expired, "FAILED");
      execution.refresh(expired);
      assertThat(status(all)).isEqualTo("RUNNING");
      assertThat(status(single)).isEqualTo("RUNNING");
      assertThat(results(all))
          .containsExactlyInAnyOrder(
              new Outcome(a, "RUNNING", null), new Outcome(b, "FAILED", null));

      finish(append, "SUCCEEDED");
      db.sql(
              "UPDATE job_project_result SET status='SUCCEEDED',normal_extracted_record_count=4 WHERE job_id=?")
          .param(append)
          .update();
      execution.refresh(collection);
      assertThat(status(single)).isEqualTo("SUCCEEDED");
      assertThat(status(all)).isEqualTo("PARTIAL");
      assertThat(status(separate)).isEqualTo("FAILED");
      assertThat(results(all))
          .containsExactlyInAnyOrder(
              new Outcome(a, "SUCCEEDED", 4), new Outcome(b, "FAILED", null));
      var completed = completedAt(all);
      assertThat(completed).isNotNull();
      execution.refresh(collection);
      execution.refresh(expired);
      assertThat(completedAt(all)).isEqualTo(completed);
      assertThat(status(all)).isEqualTo("PARTIAL");

      var waiting = job("MANUAL", owner, null, b);
      db.sql("UPDATE project_source SET status='NEEDS_REVIEW' WHERE project_source_id=?")
          .param(b)
          .update();
      execution.discardInactive();
      assertThat(status(waiting)).isEqualTo("FAILED");
    });
  }

  private UUID project() {
    var id = UUID.randomUUID();
    db.sql(
            "INSERT INTO project(project_id,owner_id,name,collection_purpose,email_enabled,status) VALUES(?,?,'test','test',false,'ACTIVE')")
        .params(id, UUID.randomUUID())
        .update();
    return id;
  }

  private UUID source() {
    var id = UUID.randomUUID();
    db.sql(
            "INSERT INTO shared_source(source_id,list_url,navigation_revision,list_navigation_rules,status) VALUES(?, 'https://example.org',1,'{}','ACTIVE')")
        .param(id)
        .update();
    return id;
  }

  private UUID link(UUID project, UUID source) {
    var id = UUID.randomUUID();
    db.sql(
            "INSERT INTO project_source(project_source_id,project_id,source_id,submitted_list_url,status) VALUES(?,?,?,'https://example.org','ACTIVE')")
        .params(id, project, source)
        .update();
    return id;
  }

  private UUID job(String type, UUID project, UUID source, UUID... links) {
    var id = UUID.randomUUID();
    db.sql("INSERT INTO job(job_id,job_type,project_id,source_id,status) VALUES(?,?,?,?,'RUNNING')")
        .params(id, type, project, source)
        .update();
    for (var link : links) {
      db.sql("INSERT INTO job_project_result(job_id,project_source_id,status) VALUES(?,?,'QUEUED')")
          .params(id, link)
          .update();
    }
    return id;
  }

  private void finish(UUID job, String status) {
    db.sql("UPDATE job SET status=?,completed_at=clock_timestamp() WHERE job_id=?")
        .params(status, job)
        .update();
  }

  private String status(UUID job) {
    return db.sql("SELECT status FROM job WHERE job_id=?").param(job).query(String.class).single();
  }

  private OffsetDateTime completedAt(UUID job) {
    return db.sql("SELECT completed_at FROM job WHERE job_id=?")
        .param(job)
        .query((r, n) -> r.getObject(1, OffsetDateTime.class))
        .single();
  }

  private List<Outcome> results(UUID request) {
    return db.sql(
            """
            SELECT project_source_id,status,normal_extracted_record_count
            FROM job_project_result WHERE job_id=?
            """)
        .param(request)
        .query((r, n) ->
            new Outcome(r.getObject(1, UUID.class), r.getString(2), r.getObject(3, Integer.class)))
        .list();
  }
}
