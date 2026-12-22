package com.weavo.ingestion.query;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 실제 테이블에 데이터를 넣고 내부 HTTP로 조회한다. 시나리오가 끝나면 모두 롤백한다. */
public final class QueryProbe {
  static final String TOKEN = "Bearer control-test";
  private final JdbcClient db;
  private final MockMvc mvc;
  private final ObjectMapper json;
  private final TransactionTemplate transactions;

  public QueryProbe(
      JdbcClient db, MockMvc mvc, ObjectMapper json, TransactionTemplate transactions) {
    this.db = db;
    this.mvc = mvc;
    this.json = json;
    this.transactions = transactions;
  }

  public Object latest(JsonNode input) {
    return rollback(() -> {
      var project = UUID.randomUUID();
      var field = publish(db, project, 1);
      var targets = new ArrayList<Map<String, UUID>>();
      for (var count : input.path("counts")) {
        var source = UUID.randomUUID();
        targets.add(Map.of("project_id", project, "project_source_id", source));
        for (int i = 1; i <= count.intValue(); i++) record(db, project, source, 1, null, field, i);
      }
      var response =
          query(
              "/internal/v1/project-sources/latest-records:query",
              Map.of("source_id", UUID.randomUUID(), "targets", targets));
      var counts = new ArrayList<Integer>();
      boolean newestFirst = true;
      int index = 0;
      for (var target : response.path("projects")) {
        var rows = target.path("latest_records");
        counts.add(rows.size());
        int expected = input.path("counts").get(index++).intValue();
        for (var row : rows) {
          newestFirst &= row.path("field_values").path(field.toString()).intValue() == expected--;
        }
      }
      return Map.of("counts", counts, "newestFirst", newestFirst);
    });
  }

  public Object resolve(JsonNode input) {
    return rollback(() -> {
      var ids = new java.util.HashMap<String, UUID>();
      for (var name : input.path("exists")) {
        var project = UUID.randomUUID();
        ids.put(name.stringValue(), project);
        publish(db, project, 1);
      }
      var requested = new ArrayList<UUID>();
      for (var name : input.path("requestedProjects")) requested.add(ids.get(name.stringValue()));
      var response = query("/internal/v1/project-schemas:query", Map.of("project_ids", requested));
      var names = new ArrayList<String>();
      for (var project : response.path("projects")) {
        if (!project.path("is_public").booleanValue()) continue;
        var id = UUID.fromString(project.path("project_id").stringValue());
        ids.forEach((name, value) -> {
          if (value.equals(id)) names.add(name);
        });
      }
      return Map.of("returnedProjects", names);
    });
  }

  private JsonNode query(String path, Object body) throws Exception {
    var response =
        mvc.perform(
                post(path)
                    .header("Authorization", TOKEN)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)))
            .andReturn()
            .getResponse();
    if (response.getStatus() != 200) throw new AssertionError("HTTP " + response.getStatus());
    return json.readTree(response.getContentAsString());
  }

  private Object rollback(java.util.concurrent.Callable<Object> work) {
    return transactions.execute(tx -> {
      tx.setRollbackOnly();
      try {
        return work.call();
      } catch (Exception failure) {
        throw new AssertionError("내부 조회 검증 실패", failure);
      }
    });
  }

  static UUID publish(JdbcClient db, UUID project, int version) {
    project(db, project, version);
    return schema(db, project, version, "PUBLISHED").getFirst();
  }

  static void project(JdbcClient db, UUID project, Integer version) {
    db.sql(
            "INSERT INTO project_data_state(project_id,active_schema_version,schema_metadata_revision,write_state) VALUES (?,?,?,'ACTIVE')")
        .params(project, version, version == null ? null : 1L)
        .update();
  }

  /** 표시 순서와 저장 순서를 반대로 넣어 정렬도 확인한다. */
  static List<UUID> schema(JdbcClient db, UUID project, int version, String status) {
    db.sql("INSERT INTO project_schema(project_id,schema_version,status) VALUES (?,?,?)")
        .params(project, version, status)
        .update();
    var fields = List.of(UUID.randomUUID(), UUID.randomUUID());
    for (int order = 1; order >= 0; order--) {
      db.sql(
              "INSERT INTO schema_field(project_id,schema_version,field_id,api_name,display_name,display_order,field_type,nullable) VALUES (?,?,?,?,?,?,'number',true)")
          .params(project, version, fields.get(order), "f" + order, "필드 " + order, order)
          .update();
    }
    return fields;
  }

  static void record(
      JdbcClient db,
      UUID project,
      UUID source,
      int version,
      UUID prepareJob,
      UUID field,
      Object value) {
    db.sql(
            "INSERT INTO record(project_id,project_source_id,schema_version,prepare_job_id,field_values,collected_at) VALUES (?,?,?,?,CAST(? AS jsonb),now())")
        .params(project, source, version, prepareJob, "{\"" + field + "\":" + value + "}")
        .update();
  }
}
