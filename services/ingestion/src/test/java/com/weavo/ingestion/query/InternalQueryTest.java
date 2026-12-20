package com.weavo.ingestion.query;

import static com.weavo.ingestion.query.QueryProbe.project;
import static com.weavo.ingestion.query.QueryProbe.publish;
import static com.weavo.ingestion.query.QueryProbe.record;
import static com.weavo.ingestion.query.QueryProbe.schema;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.weavo.http.ApiError;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = "weavo.control.token=control-test")
@AutoConfigureMockMvc
@Transactional
class InternalQueryTest {
  private static final String LATEST = "/internal/v1/project-sources/latest-records:query";
  private static final String SCHEMAS = "/internal/v1/project-schemas:query";
  private static final String PREVIEW = "/internal/source-data/deletion-preview";

  @Autowired JdbcClient db;
  @Autowired MockMvc mvc;
  @Autowired ObjectMapper json;

  private final UUID project = UUID.randomUUID();
  private final UUID source = UUID.randomUUID();

  @Test
  void readsOnlyThePublishedVersion() throws Exception {
    var field = publish(db, project, 1);
    var next = schema(db, project, 2, "PREPARED").getFirst();
    record(db, project, source, 1, null, field, "12345678901234567890.125");
    record(db, project, source, 1, UUID.randomUUID(), field, 2);
    record(db, project, source, 2, UUID.randomUUID(), next, 3);
    record(db, project, UUID.randomUUID(), 1, null, field, 4);

    send(LATEST, latest(project))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.projects.length()").value(1))
        .andExpect(jsonPath("$.projects[0].schema_version").value(1))
        .andExpect(jsonPath("$.projects[0].dataset_revision").value(0))
        .andExpect(jsonPath("$.projects[0].latest_records.length()").value(1))
        .andExpect(content().string(containsString("12345678901234567890.125")));
    send(PREVIEW, Map.of("project_id", project, "project_source_id", source))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.record_count").value(1));
    send(SCHEMAS, Map.of("project_ids", List.of(project)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.projects[0].is_public").value(true))
        .andExpect(jsonPath("$.projects[0].schema_version").value(1))
        .andExpect(jsonPath("$.projects[0].schema_metadata_revision").value(1))
        .andExpect(jsonPath("$.projects[0].schema.fields[0].field_id").value(field.toString()))
        .andExpect(jsonPath("$.projects[0].schema.fields[0].type").value("number"))
        .andExpect(jsonPath("$.projects[0].schema.fields[1].display_order").value(1));
    prepared(2).andExpect(status().isNotFound());
  }

  @Test
  void returnsThePreparedDefinitionBeforeFirstPublication() throws Exception {
    project(db, project, null);
    var fields = schema(db, project, 1, "PREPARED");
    var unknown = UUID.randomUUID();

    prepared(1)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.project_id").value(project.toString()))
        .andExpect(jsonPath("$.fields.length()").value(2))
        .andExpect(jsonPath("$.fields[0].field_id").value(fields.getFirst().toString()));
    prepared(2).andExpect(status().isNotFound());
    var body =
        send(SCHEMAS, Map.of("project_ids", List.of(unknown, project)))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    var projects = json.readTree(body).path("projects");
    assertThat(projects.size()).isEqualTo(2);
    for (var row : projects) {
      assertThat(row.path("is_public").booleanValue()).isFalse();
      for (String name : List.of("schema_version", "schema_metadata_revision", "schema")) {
        assertThat(row.has(name)).isTrue();
        assertThat(row.get(name).isNull()).isTrue();
      }
    }
    send(LATEST, latest(project))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error.code").value("PROJECT_NOT_PUBLISHED"));

    db.sql("UPDATE project_data_state SET write_state='DELETED' WHERE project_id=?")
        .param(project)
        .update();
    prepared(1).andExpect(status().isNotFound());
  }

  @Test
  void rejectsCallersWithoutTheControlToken() throws Exception {
    var body = json.writeValueAsString(Map.of("project_ids", List.of(project)));
    var type = MediaType.APPLICATION_JSON;
    mvc.perform(post(SCHEMAS).contentType(type).content(body))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    mvc.perform(
            post(SCHEMAS).header("Authorization", "Bearer other").contentType(type).content(body))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void rejectsIncompleteRequests() throws Exception {
    send(LATEST, Map.of("source_id", source, "targets", List.of()))
        .andExpect(status().isBadRequest());
    send(LATEST, Map.of("source_id", source, "targets", List.of(Map.of("project_id", project))))
        .andExpect(status().isBadRequest());
    send(PREVIEW, Map.of("project_id", project)).andExpect(status().isBadRequest());
  }

  @Test
  void reportsAnUnavailableDatabaseInsteadOfAnEmptyResult() {
    var down =
        JdbcClient.create(new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:1/unavailable"));
    var queries =
        new InternalQueryController(
            new RecordQuery(down), new SchemaQuery(down), new DeletionPreviewQuery(down));
    var target = new InternalQueryController.SourceTarget(project, source);

    var latest = queries.latest(new InternalQueryController.LatestRequest(source, List.of(target)));
    assertThat(latest.getStatusCode().value()).isEqualTo(503);
    var error = ((ApiError) latest.getBody()).error();
    assertThat(error.code()).isEqualTo("LATEST_RECORDS_QUERY_FAILED");
    assertThat(error.retryable()).isTrue();
    assertThat(error.details()).containsEntry("project_ids", List.of(project));
    assertThat(
            queries
                .schemas(new InternalQueryController.SchemasRequest(List.of(project)))
                .getStatusCode()
                .value())
        .isEqualTo(503);
    assertThat(queries.prepared(project, 1).getStatusCode().value()).isEqualTo(503);
    assertThat(queries.deletionPreview(target).getStatusCode().value()).isEqualTo(503);
  }

  private Object latest(UUID id) {
    return Map.of(
        "source_id",
        UUID.randomUUID(),
        "targets",
        List.of(Map.of("project_id", id, "project_source_id", source)));
  }

  private ResultActions prepared(int version) throws Exception {
    return mvc.perform(
        get("/internal/v1/projects/{p}/schemas/{v}/prepared", project, version)
            .header("Authorization", QueryProbe.TOKEN));
  }

  private ResultActions send(String path, Object body) throws Exception {
    return mvc.perform(
        post(path)
            .header("Authorization", QueryProbe.TOKEN)
            .contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(body)));
  }
}
