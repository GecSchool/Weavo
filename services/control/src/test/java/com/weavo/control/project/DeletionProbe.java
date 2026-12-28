package com.weavo.control.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.control.project.application.ProjectDeletions;
import com.weavo.control.project.infrastructure.AccountDeletionNotifications;
import com.weavo.testing.Messages;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.*;
import tools.jackson.databind.node.ObjectNode;

public record DeletionProbe(
    JdbcClient db,
    MockMvc mvc,
    ObjectMapper json,
    TransactionTemplate tx,
    ProjectDeletions deletions,
    UUID owner) {

  public Object observe(JsonNode input) {
    return tx.execute(state -> {
      state.setRollbackOnly();
      try {
        return input.has("owned") ? withdraw(input) : deleteProject(input);
      } catch (Exception failure) {
        throw new AssertionError(failure);
      }
    });
  }

  public void verifyWaitsForArtifacts() {
    tx.executeWithoutResult(state -> {
      state.setRollbackOnly();
      var project = project(owner);
      var analysis = UUID.randomUUID();
      db.sql(
              "INSERT INTO analysis(analysis_id,project_id,mode,current_revision,status) VALUES(?,?,'INITIAL',1,'READY')")
          .params(analysis, project)
          .update();
      var job = deletions.delete(owner, project).orElseThrow();
      accept(job, project, "project-data.deleted");
      assertThat(
              db.sql("SELECT status FROM project WHERE project_id=?")
                  .param(project)
                  .query(String.class)
                  .single())
          .isEqualTo("DELETING");
      assertThat(deletions.delete(owner, project)).contains(job);
      deletions.finishArtifactDeletion(job);
      assertThat(
              db.sql("SELECT status FROM job WHERE job_id=?")
                  .param(job)
                  .query(String.class)
                  .single())
          .isEqualTo("RUNNING");
      db.sql(
              "UPDATE project_artifact_cleanup SET completed_at=clock_timestamp() WHERE cleanup_job_id=?")
          .param(job)
          .update();
      deletions.finishArtifactDeletion(job);
      assertThat(
              db.sql("SELECT status FROM job WHERE job_id=?")
                  .param(job)
                  .query(String.class)
                  .single())
          .isEqualTo("SUCCEEDED");
      assertThat(
              db.sql("SELECT count(*) FROM project WHERE project_id=?")
                  .param(project)
                  .query(Integer.class)
                  .single())
          .isZero();
    });
  }

  private Object deleteProject(JsonNode input) throws Exception {
    var project = project(owner);
    UUID source = null;
    if (input.has("remaining")) {
      source = UUID.randomUUID();
      db.sql(
              "INSERT INTO shared_source(source_id,list_url,navigation_revision,list_navigation_rules,status,latest_snapshot_ref) VALUES(?,'https://shared.example',1,'{}','ACTIVE','{\"bucket\":\"artifacts\",\"key\":\"collections/shared/manifest.json\"}')")
          .param(source)
          .update();
      db.sql(
              "INSERT INTO collection_schedule(source_id,start_at,schedule_arn) VALUES(?,clock_timestamp(),'fixture')")
          .param(source)
          .update();
      link(project, source);
      for (int i = 0; i < input.get("remaining").intValue(); i++)
        link(project(UUID.randomUUID()), source);
    }
    String path = "/control/v1/projects/" + project;
    request(delete(path).queryParam("confirm", "false"), "recheck-flow", 400);
    var first = request(delete(path).queryParam("confirm", "true"), "recheck-flow", 202);
    assertThat(request(delete(path).queryParam("confirm", "true"), "recheck-flow", 202))
        .isEqualTo(first);
    var job = UUID.fromString(first.get("job_id").stringValue());
    var commands = commands(project);
    if (!input.has("message")) {
      var collection =
          mvc.perform(post(path + "/collect").header("Authorization", "Bearer recheck-flow"))
              .andReturn()
              .getResponse();
      assertThat(collection.getStatus()).isEqualTo(404);
      return Map.of(
          "http",
          202,
          "outbox",
          commands.stream().map(c -> c.get("command_type").stringValue()).toList(),
          "collectAllowed",
          collection.getStatus() == 202);
    }
    accept(job, project, input.get("message").stringValue());
    boolean deleted =
        db.sql("SELECT NOT EXISTS(SELECT 1 FROM project WHERE project_id=?)")
            .param(project)
            .query(Boolean.class)
            .single();
    if (input.has("remaining")) {
      var retained =
          db.sql(
                  """
                  SELECT s.latest_snapshot_ref IS NOT NULL,EXISTS(SELECT 1 FROM collection_schedule c WHERE c.source_id=s.source_id)
                  FROM shared_source s WHERE s.source_id=?
                  """)
              .param(source)
              .query((r, n) ->
                  Map.of(
                      "deleted",
                      deleted,
                      "sharedSnapshotRemoved",
                      !r.getBoolean(1),
                      "scheduleRemoved",
                      !r.getBoolean(2)))
              .single();
      request(get(path), "recheck-flow", 404);
      assertThat(
              db.sql("SELECT count(*) FROM project_source WHERE source_id=?")
                  .param(source)
                  .query(Integer.class)
                  .single())
          .isEqualTo(input.get("remaining").intValue());
      return retained;
    }
    var status =
        db.sql("SELECT status FROM project WHERE project_id=?")
            .param(project)
            .query(String.class)
            .single();
    request(get(path), "recheck-flow", 404);
    return Map.of("deleted", deleted, "retryableStateRetained", status.equals("DELETE_FAILED"));
  }

  private Object withdraw(JsonNode input) throws Exception {
    var projects = new ArrayList<UUID>();
    for (int i = 0; i < input.get("owned").intValue(); i++) projects.add(project(owner));
    var foreign = project(UUID.randomUUID());
    String endpoint = "/internal/v1/account-deletions";
    String body = json.createObjectNode().put("owner_id", owner.toString()).toString();
    request(post(endpoint).content(body), "recheck-flow", 401);
    var start = request(post(endpoint).content(body), "auth-test", 202);
    var repeat = request(post(endpoint).content(body), "auth-test", 202);
    var parent = UUID.fromString(start.get("job_id").stringValue());
    int deletions = 0;
    for (var project : projects) {
      var commands = commands(project);
      assertThat(commands).hasSize(1);
      var command = commands.getFirst();
      assertThat(command.get("parent_job_id").stringValue()).isEqualTo(parent.toString());
      accept(UUID.fromString(command.get("job_id").stringValue()), project, "project-data.deleted");
      deletions++;
    }
    assertThat(commands(foreign)).isEmpty();
    var sent = new CopyOnWriteArrayList<String>();
    var server = com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        endpoint + "/" + parent + "/complete",
        exchange -> {
          try (exchange) {
            sent.add(
                new String(
                    exchange.getRequestBody().readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8));
            if (sent.size() == 1 && input.path("callbackLost").booleanValue())
              exchange.sendResponseHeaders(503, -1);
            else exchange.sendResponseHeaders(204, -1);
          }
        });
    server.start();
    try {
      var client =
          new AccountDeletionNotifications(
              db,
              json,
              URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
              "local-test");
      assertThat(client.sendOne()).isTrue();
      assertThat(
              db.sql("SELECT notified_at IS NULL FROM account_deletion WHERE job_id=?")
                  .param(parent)
                  .query(Boolean.class)
                  .single())
          .isTrue();
      db.sql("UPDATE account_deletion SET notify_after=clock_timestamp() WHERE job_id=?")
          .param(parent)
          .update();
      assertThat(client.sendOne()).isTrue();
      assertThat(client.sendOne()).isFalse();
      assertThat(sent).hasSize(2);
      assertThat(sent.getFirst()).isEqualTo(sent.getLast());
      assertThat(json.readTree(sent.getFirst()).get("owner_id").stringValue())
          .isEqualTo(owner.toString());
      return Map.of(
          "deletions", deletions, "callbacks", sent.size(), "sameCleanup", start.equals(repeat));
    } finally {
      server.stop(0);
    }
  }

  private List<JsonNode> commands(UUID project) {
    return db.sql(
            "SELECT payload::text FROM job JOIN outbox USING(job_id) WHERE project_id=? AND message_type='project-data.delete'")
        .param(project)
        .query((r, n) -> json.readTree(r.getString(1)))
        .list();
  }

  private void accept(UUID job, UUID project, String type) {
    var request = commands(project).getFirst();
    var event = Messages.resultFor((ObjectNode) request, type);
    ((ObjectNode) event.get("payload")).put("project_id", project.toString());
    assertThat(event.get("job_id").stringValue()).isEqualTo(job.toString());
    assertThat(deletions.receive(event)).isEqualTo(Outcome.ACCEPTED);
    assertThat(deletions.receive(event)).isEqualTo(Outcome.DUPLICATE);
  }

  private UUID project(UUID owner) {
    var id = UUID.randomUUID();
    db.sql(
            "INSERT INTO project(project_id,owner_id,name,collection_purpose,email_enabled,status) VALUES(?,?,'Test','Notice',false,'ACTIVE')")
        .params(id, owner)
        .update();
    return id;
  }

  private void link(UUID project, UUID source) {
    db.sql(
            "INSERT INTO project_source(project_source_id,project_id,source_id,submitted_list_url,status,connector_revision) VALUES(?,?,?,'https://shared.example','ACTIVE',1)")
        .params(UUID.randomUUID(), project, source)
        .update();
  }

  private JsonNode request(MockHttpServletRequestBuilder request, String token, int status)
      throws Exception {
    var response =
        mvc.perform(
                request.header("Authorization", "Bearer " + token).contentType("application/json"))
            .andReturn()
            .getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    return response.getContentAsByteArray().length == 0
        ? json.nullNode()
        : json.readTree(response.getContentAsByteArray());
  }
}
