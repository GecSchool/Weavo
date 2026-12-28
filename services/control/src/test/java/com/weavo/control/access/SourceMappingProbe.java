package com.weavo.control.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

record SourceMappingProbe(
    JdbcClient db, MockMvc mvc, ObjectMapper json, TransactionTemplate transactions) {
  Object observe(String id, JsonNode input) {
    return transactions.execute(tx -> {
      tx.setRollbackOnly();
      try {
        return check(id, input);
      } catch (Exception e) {
        throw new AssertionError("출처 매핑 HTTP 검증 실패", e);
      }
    });
  }

  private Object check(String id, JsonNode input) throws Exception {
    var project = UUID.randomUUID();
    var owner = UUID.randomUUID();
    db.sql(
            "INSERT INTO project(project_id,owner_id,name,collection_purpose,email_enabled,status) VALUES(?,?,'test','test',false,'ACTIVE')")
        .params(project, owner)
        .update();
    if (id.equals("control-access") || id.equals("control-bad-token")) {
      boolean user = input.has("credential");
      var request =
          get("/internal/v1/projects/{p}/access", project)
              .header("Authorization", user ? "Bearer user-test" : "Bearer data-test")
              .header("X-Principal-Type", input.path("principal").asString("USER"))
              .header(
                  "X-Principal-Id",
                  input.path("owner").asBoolean(false) ? owner : UUID.randomUUID())
              .header("X-Access-Scope", input.path("scope").asString("READ"));
      var response = mvc.perform(request).andReturn().getResponse();
      return user
          ? Map.of("allowed", response.getStatus() == 200)
          : Map.of("http", response.getStatus());
    }
    var source = UUID.randomUUID();
    var link = UUID.randomUUID();
    db.sql(
            "INSERT INTO shared_source(source_id,list_url,navigation_revision,list_navigation_rules,status) VALUES(?,'https://test.example',1,'{}','ACTIVE')")
        .param(source)
        .update();
    db.sql(
            "INSERT INTO project_source(project_source_id,project_id,submitted_list_url,status) VALUES(?,?,'https://test.example','PENDING')")
        .params(link, project)
        .update();
    var path = "/internal/v1/projects/" + project + "/source-mappings";
    var lookup = get(path).header("Authorization", "Bearer data-test");
    var before =
        json.readTree(mvc.perform(lookup).andReturn().getResponse().getContentAsByteArray());
    assertThat(before.path("sources").size()).isZero();
    if (input.path("approved").asBoolean(false)) {
      db.sql("UPDATE project_source SET status=?,source_id=? WHERE project_source_id=?")
          .params(input.path("applying").asBoolean(false) ? "APPLYING" : "ACTIVE", source, link)
          .update();
    }
    var req =
        post("/internal/v1/project-sources:resolve")
            .header("Authorization", "Bearer data-test")
            .contentType("application/json")
            .content(json.writeValueAsBytes(Map.of("project_source_ids", java.util.List.of(link))));
    var response = mvc.perform(req).andReturn().getResponse();
    if (response.getStatus() == 200) {
      var mapping = json.readTree(response.getContentAsByteArray()).at("/sources/0");
      assertThat(mapping.path("source_id").asString()).isEqualTo(source.toString());
      assertThat(mapping.path("project_source_id").asString()).isEqualTo(link.toString());
      var current =
          json.readTree(mvc.perform(lookup).andReturn().getResponse().getContentAsByteArray());
      assertThat(current.path("mapping_revision").asLong())
          .isGreaterThan(before.path("mapping_revision").asLong());
      assertThat(current.at("/sources/0")).isEqualTo(mapping);
      db.sql("UPDATE project_source SET status='NEEDS_REVIEW' WHERE project_source_id=?")
          .param(link)
          .update();
      var changed =
          json.readTree(mvc.perform(lookup).andReturn().getResponse().getContentAsByteArray());
      assertThat(changed.path("mapping_revision").asLong())
          .isGreaterThan(current.path("mapping_revision").asLong());
      assertThat(changed.path("sources").size()).isZero();
      assertThat(mvc.perform(req).andReturn().getResponse().getStatus()).isEqualTo(503);
    } else assertThat(response.getStatus()).isEqualTo(503);
    return Map.of("returned", response.getStatus() == 200);
  }
}
