package com.weavo.control.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.weavo.control.project.application.ProjectCreationService;
import com.weavo.control.project.application.ProjectCreationService.Settings;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.IntStream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public record InitialAnalysisProbe(
    ProjectCreationService projects,
    JdbcClient db,
    MockMvc mvc,
    ObjectMapper json,
    TransactionTemplate transactions) {
  private record Response(int status, JsonNode body) {}

  private Response start(UUID project, List<UUID> sources, int expected) throws Exception {
    var response =
        mvc.perform(
                post("/control/v1/projects/{p}/analyses", project)
                    .header("Authorization", "Bearer analysis-flow")
                    .contentType("application/json")
                    .content(
                        json.writeValueAsBytes(
                            Map.of("mode", "initial", "project_source_ids", sources))))
            .andExpect(status().is(expected))
            .andReturn()
            .getResponse();
    return new Response(response.getStatus(), json.readTree(response.getContentAsByteArray()));
  }

  public Object observe(JsonNode input, UUID owner) throws Exception {
    int count = input.get("sources").intValue(), requests = input.get("requests").intValue();
    var urls =
        IntStream.range(0, count).mapToObj(i -> "https://s" + i + ".example/notices").toList();
    var project =
        projects
            .create(owner, UUID.randomUUID(), new Settings("공지", "학교 소식", urls, true))
            .orElseThrow();
    try {
      var sources =
          db.sql(
                  "SELECT project_source_id FROM project_source WHERE project_id=? ORDER BY project_source_id")
              .param(project)
              .query(UUID.class)
              .list();
      start(UUID.randomUUID(), sources, 404);
      start(project, List.of(UUID.randomUUID()), 400);
      var gate = new CyclicBarrier(requests);
      var results = new ArrayList<Response>();
      try (var pool = Executors.newFixedThreadPool(requests)) {
        var tasks = new ArrayList<Future<Response>>();
        for (int i = 0; i < requests; i++) {
          var ordered = (i % 2 == 0) ? sources : sources.reversed();
          tasks.add(
              pool.submit(() -> {
                gate.await(10, TimeUnit.SECONDS);
                return start(project, ordered, 202);
              }));
        }
        for (var task : tasks) results.add(task.get(15, TimeUnit.SECONDS));
      }
      var first = results.getFirst().body();
      var conflict = start(project, List.of(sources.getFirst()), 409).body().get("error");
      assertThat(conflict.get("code").stringValue()).isEqualTo("ANALYSIS_IN_PROGRESS");
      assertThat(conflict.get("details")).isEqualTo(first);
      var outbox =
          db.sql("SELECT payload::text FROM outbox JOIN job USING(job_id) WHERE project_id=?")
              .param(project)
              .query(String.class)
              .list();
      assertThat(outbox).hasSize(1);
      var command = json.readTree(outbox.getFirst());
      var payload = command.get("payload");
      assertThat(command.get("job_id")).isEqualTo(first.get("job_id"));
      assertThat(payload.get("analysis_id")).isEqualTo(first.get("analysis_id"));
      assertThat(payload.get("revision").intValue()).isOne();
      assertThat(payload.get("collection_purpose").stringValue()).isEqualTo("학교 소식");
      var sentUrls = new ArrayList<String>();
      for (var source : payload.get("sources")) {
        sentUrls.add(source.get("url").stringValue());
        assertThat(source.get("source_id").isNull()).isTrue();
      }
      assertThat(sentUrls).containsExactlyInAnyOrderElementsOf(urls);
      assertThat(
              db.sql("SELECT count(*) FROM analysis WHERE project_id=?")
                  .param(project)
                  .query(Integer.class)
                  .single())
          .isOne();
      assertThat(
              db.sql("SELECT count(*) FROM job WHERE project_id=?")
                  .param(project)
                  .query(Integer.class)
                  .single())
          .isOne();
      assertThat(
              db.sql(
                      "SELECT status='ANALYZING' AND current_analysis_id=? AND current_job_id=? FROM project WHERE project_id=?")
                  .params(
                      UUID.fromString(first.get("analysis_id").stringValue()),
                      UUID.fromString(first.get("job_id").stringValue()),
                      project)
                  .query(Boolean.class)
                  .single())
          .isTrue();
      return Map.of(
          "http",
          results.getFirst().status(),
          "sameJob",
          results.stream().allMatch(r -> first.equals(r.body())),
          "outbox",
          List.of(command.get("command_type").stringValue()),
          "purpose",
          payload.get("purpose").stringValue());
    } finally {
      transactions.executeWithoutResult(tx -> {
        db.sql("DELETE FROM outbox WHERE job_id IN (SELECT job_id FROM job WHERE project_id=?)")
            .param(project)
            .update();
        for (String table :
            List.of("job", "analysis", "project_source", "project_creation", "project"))
          db.sql("DELETE FROM " + table + " WHERE project_id=?").param(project).update();
      });
    }
  }
}
