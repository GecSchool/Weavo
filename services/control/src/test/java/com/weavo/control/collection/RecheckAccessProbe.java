package com.weavo.control.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.weavo.control.collection.application.SourceIssues;
import java.util.UUID;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;

/** 승인 완료된 프로젝트에서 열린 0건 문제만 해당 연결 하나의 재확인으로 이어진다. */
public record RecheckAccessProbe(CollectionResultProbe fixture, MockMvc mvc) {

  public void verify(UUID owner) {
    fixture
        .transactions()
        .executeWithoutResult(tx -> {
          tx.setRollbackOnly();
          var change = UUID.randomUUID();
          var command = fixture.enqueue(fixture.json().createObjectNode(), change);
          var payload = command.get("payload");
          var target = payload.get("projects").get(0);
          var project = id(target, "project_id");
          var link = id(target, "project_source_id");
          var collection = id(command, "job_id");
          var db = fixture.db();
          db.sql(
                  "UPDATE approved_change SET end_confirmed_at=clock_timestamp() WHERE change_job_id=?")
              .param(change)
              .update();
          db.sql(
                  "UPDATE job SET status='SUCCEEDED',completed_at=clock_timestamp() WHERE job_id IN (?,?)")
              .params(change, collection)
              .update();
          db.sql("UPDATE job_project_result SET status='SUCCEEDED' WHERE job_id=?")
              .param(collection)
              .update();
          db.sql("UPDATE job_execution_link SET status='SUCCEEDED' WHERE request_job_id=?")
              .param(change)
              .update();
          db.sql("UPDATE project SET status='ACTIVE',current_job_id=NULL WHERE project_id=?")
              .param(project)
              .update();
          db.sql("UPDATE project_source SET status='ACTIVE' WHERE project_source_id=?")
              .param(link)
              .update();

          request(project, link, 404);
          db.sql("UPDATE project SET owner_id=? WHERE project_id=?")
              .params(owner, project)
              .update();
          request(project, id(payload, "source_id"), 404);
          request(project, link, 409);
          var issues = new SourceIssues(db, fixture.json());
          issues.open(collection, project, link, "ACCESS_BLOCKED");
          db.sql("UPDATE source_issue SET recheck_allowed=true WHERE project_source_id=?")
              .param(link)
              .update();
          request(project, link, 409);
          issues.open(collection, project, link, "EMPTY_EXTRACTION");
          db.sql("UPDATE source_issue SET resolved_at=clock_timestamp() WHERE project_source_id=?")
              .param(link)
              .update();
          request(project, link, 409);
          assertThat(
                  db.sql("SELECT count(*) FROM analysis WHERE project_id=?")
                      .param(project)
                      .query(Integer.class)
                      .single())
              .isOne();
          assertThat(
                  db.sql("SELECT count(*) FROM job WHERE project_id=? AND job_type='ANALYSIS'")
                      .param(project)
                      .query(Integer.class)
                      .single())
              .isZero();

          issues.open(collection, project, link, "EMPTY_EXTRACTION");
          var accepted = request(project, link, 202);
          assertThat(request(project, link, 202)).isEqualTo(accepted);
          checkCommand(accepted, command);
        });
  }

  private JsonNode request(UUID project, UUID link, int expected) {
    try {
      var response =
          mvc.perform(
                  post("/control/v1/projects/{p}/sources/{s}/recheck", project, link)
                      .header("Authorization", "Bearer recheck-flow"))
              .andExpect(status().is(expected))
              .andReturn()
              .getResponse();
      return fixture.json().readTree(response.getContentAsByteArray());
    } catch (Exception e) {
      throw new AssertionError("출처 재확인 요청 실패", e);
    }
  }

  private void checkCommand(JsonNode accepted, JsonNode collection) {
    var original = collection.get("payload");
    var target = original.get("projects").get(0);
    var command =
        fixture
            .db()
            .sql(
                """
                SELECT o.payload::text FROM job j JOIN outbox o USING(job_id)
                WHERE j.project_id=? AND o.worker_queue='analysis' AND o.message_type='analysis.execute'
                """)
            .param(id(target, "project_id"))
            .query((r, n) -> fixture.json().readTree(r.getString(1)))
            .single();
    assertThat(id(command, "job_id")).isEqualTo(id(accepted, "job_id"));
    var payload = command.get("payload");
    assertThat(id(payload, "analysis_id")).isEqualTo(id(accepted, "analysis_id"));
    assertThat(payload.get("purpose").stringValue()).isEqualTo("RECHECK_SOURCE");
    var context = payload.get("failure_context");
    assertThat(context.get("scope").stringValue()).isEqualTo("PROJECT_SOURCE");
    assertThat(context.get("source_job_id")).isEqualTo(collection.get("job_id"));
    assertThat(context.get("project_id")).isEqualTo(target.get("project_id"));
    assertThat(context.get("error").get("code").stringValue()).isEqualTo("EMPTY_EXTRACTION");
    var sources = payload.get("sources");
    assertThat(sources.size()).isOne();
    for (var row : new JsonNode[] {context, sources.get(0)}) {
      assertThat(row.get("source_id")).isEqualTo(original.get("source_id"));
      assertThat(row.get("project_source_id")).isEqualTo(target.get("project_source_id"));
    }
    var candidate = payload.get("current_candidate");
    assertThat(candidate.get("schema")).isEqualTo(target.get("schema"));
    var configs = candidate.get("source_configs");
    assertThat(configs.size()).isOne();
    var config = configs.get(0);
    assertThat(config.get("navigation")).isEqualTo(original.get("navigation"));
    for (var field : new String[] {"project_source_id", "connector_revision", "field_connectors"})
      assertThat(config.get(field)).isEqualTo(target.get(field));
  }

  private static UUID id(JsonNode node, String field) {
    return UUID.fromString(node.get(field).stringValue());
  }
}
