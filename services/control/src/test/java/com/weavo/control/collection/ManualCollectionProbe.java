package com.weavo.control.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.weavo.control.collection.application.ManualDispatch;
import com.weavo.control.collection.domain.LatestRecordCoverage.Target;
import com.weavo.control.collection.infrastructure.CollectionInputs;
import com.weavo.testing.Messages;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 수동 수집 접수와 이후 발행을 나누어 작업 원장과 실제 명령을 대조한다. */
public record ManualCollectionProbe(
    JdbcClient db,
    MockMvc mvc,
    ObjectMapper json,
    TransactionTemplate transactions,
    ManualDispatch dispatch,
    CollectionInputs inputs,
    String priorityQueue) {

  public Object observe(UUID owner, JsonNode input) {
    return transactions.execute(tx -> {
      tx.setRollbackOnly();
      try {
        return exercise(owner, input);
      } catch (Exception e) {
        throw new AssertionError("수동 수집 흐름 검증 실패", e);
      }
    });
  }

  private Object exercise(UUID owner, JsonNode input) throws Exception {
    var project = project(owner);
    var path = "/control/v1/projects/" + project;
    if (input.has("activeSources")) {
      var response = postCollect(path, 409);
      int jobs =
          db.sql("SELECT count(*) FROM job WHERE project_id=?")
              .param(project)
              .query(Integer.class)
              .single();
      return Map.of(
          "http",
          response.status(),
          "code",
          response.body().get("code").stringValue(),
          "jobs",
          jobs);
    }
    var example = Messages.example("collection.execute").get("payload");
    var source = source(example);
    var navigation = example.get("navigation");
    var target = example.get("projects").get(0);
    var link = connect(project, source, example);
    var sourcePath = path + "/sources/" + link;
    postCollect("/control/v1/projects/" + project(UUID.randomUUID()), 404);
    postCollect(path + "/sources/" + UUID.randomUUID(), 404);
    if (input.has("participating")) {
      boolean participating = input.get("participating").booleanValue();
      var other = project(UUID.randomUUID());
      var busyLink = participating ? link : connect(other, source, example);
      var active = running(source, busyLink);
      var response =
          postCollect("source".equals(input.get("scope").stringValue()) ? sourcePath : path, 202);
      var request = requestId(response, project);
      assertThat(dispatch.dispatch(source)).isFalse();
      if (participating) {
        var second = requestId(postCollect(sourcePath, 202), project);
        assertThat(second).isNotEqualTo(request);
        assertThat(linked(second, active, link)).isTrue();
        return Map.of(
            "http",
            response.status(),
            "newCollections",
            collections(source) - 1,
            "linked",
            linked(request, active, link));
      }
      boolean reserved = queued(request, link);
      assertThat(linked(request, active, link)).isFalse();
      int interrupted =
          db.sql("SELECT count(*) FROM job WHERE job_id=? AND status<>'RUNNING'")
              .param(active)
              .query(Integer.class)
              .single();
      // 기존 수집이 끝났어도 해당 적재가 진행 중인 동안 다음 수집을 시작할 수 없다.
      db.sql("UPDATE job SET status='SUCCEEDED', completed_at=clock_timestamp() WHERE job_id=?")
          .param(active)
          .update();
      var child = UUID.randomUUID();
      db.sql(
              """
              INSERT INTO job(job_id,parent_job_id,source_id,job_type,status)
              VALUES(?,?,?,'INGESTION','QUEUED')
              """)
          .params(child, active, source)
          .update();
      db.sql(
              "UPDATE job_project_result SET status='SUCCEEDED',can_ingest=true,ingestion_job_id=? WHERE job_id=?")
          .params(child, active)
          .update();
      assertThat(dispatch.dispatch(source)).isFalse();
      assertThat(queued(request, link)).isTrue();
      int immediate = collections(source) - 1;
      db.sql("UPDATE job SET status='SUCCEEDED',completed_at=clock_timestamp() WHERE job_id=?")
          .param(child)
          .update();
      var baseline = new CollectionInputs.Input(1, target.get("schema"), json.createArrayNode());
      var previous =
          new CollectionInputs.Input(1, target.get("schema"), target.get("latest_records"));
      when(inputs.load(
              org.mockito.ArgumentMatchers.eq(source), org.mockito.ArgumentMatchers.anyList()))
          .thenAnswer(call -> {
            List<Target> requested = call.getArgument(1);
            assertThat(requested)
                .containsExactlyInAnyOrder(new Target(project, link), new Target(other, busyLink));
            return Map.of(link, baseline, busyLink, previous);
          });
      assertThat(dispatch.dispatch(source)).isTrue();
      assertThat(dispatch.dispatch(source)).isFalse();
      assertThat(collections(source)).isEqualTo(2);
      var next =
          db.sql(
                  """
                  SELECT o.payload::text FROM outbox o JOIN job j USING(job_id)
                  WHERE j.source_id=? AND o.message_type='collection.execute' AND o.worker_queue='priority'
                  """)
              .param(source)
              .query((r, n) -> json.readTree(r.getString(1)))
              .single();
      assertThat(linked(request, UUID.fromString(next.get("job_id").stringValue()), link)).isTrue();
      var command = next.get("payload");
      assertThat(command.get("max_duration_seconds").intValue()).isEqualTo(300);
      assertThat(command.get("projects").size()).isEqualTo(2);
      for (var row : command.get("projects")) {
        boolean mine = row.get("project_source_id").stringValue().equals(link.toString());
        assertThat(row.get("collection_mode").stringValue())
            .isEqualTo(mine ? "FULL" : "INCREMENTAL");
      }
      return Map.of(
          "reserved", reserved, "interruptions", interrupted, "immediateCollections", immediate);
    }

    var request = requestId(postCollect(path, 202), project);
    assertThat(queued(request, link)).isTrue();
    assertThat(collections(source)).isZero();
    var targets = List.of(new Target(project, link));
    if (input.has("latestHttp")) {
      when(inputs.load(source, targets))
          .thenThrow(
              new IllegalStateException(
                  "Ingestion query returned " + input.get("latestHttp").intValue()));
      assertThat(dispatch.dispatch(source)).isFalse();
      verify(inputs).load(source, targets);
      assertThat(collections(source)).isZero();
      var outbox =
          db.sql(
                  """
                  SELECT o.message_type FROM outbox o JOIN job j USING(job_id)
                  WHERE j.source_id=? OR j.project_id=?
                  """)
              .params(source, project)
              .query(String.class)
              .list();
      return Map.of("outbox", outbox);
    }
    var latest = json.createArrayNode();
    for (int i = 0; i < input.get("latest").get(0).intValue(); i++)
      latest.add(target.get("latest_records").get(i));
    when(inputs.load(source, targets))
        .thenReturn(
            Map.of(
                link,
                new CollectionInputs.Input(
                    target.get("schema_version").intValue(), target.get("schema"), latest)));
    assertThat(dispatch.dispatch(source)).isTrue();
    verify(inputs).load(source, targets);
    assertThat(collections(source)).isEqualTo(1);
    var command =
        db.sql(
                """
                SELECT o.payload::text FROM outbox o JOIN job j USING(job_id)
                WHERE j.source_id=? AND j.job_type='COLLECTION' AND j.status='QUEUED'
                  AND o.message_type='collection.execute' AND o.worker_queue='priority'
                """)
            .param(source)
            .query((r, n) -> json.readTree(r.getString(1)))
            .single();
    var execution = UUID.fromString(command.get("job_id").stringValue());
    assertThat(linked(request, execution, link)).isTrue();
    var second = requestId(postCollect(sourcePath, 202), project);
    assertThat(second).isNotEqualTo(request);
    assertThat(linked(second, execution, link)).isTrue();
    assertThat(collections(source)).isEqualTo(1);
    var payload = command.get("payload");
    assertThat(payload.get("source_id").stringValue()).isEqualTo(source.toString());
    assertThat(payload.get("navigation")).isEqualTo(navigation);
    assertThat(payload.get("projects").size()).isEqualTo(1);
    var queued = payload.get("projects").get(0);
    assertThat(queued.get("project_id").stringValue()).isEqualTo(project.toString());
    assertThat(queued.get("project_source_id").stringValue()).isEqualTo(link.toString());
    assertThat(queued.get("collection_mode").stringValue()).isEqualTo("INCREMENTAL");
    assertThat(queued.get("latest_records")).isEqualTo(latest);
    assertThat(queued.get("field_connectors")).isEqualTo(target.get("field_connectors"));
    return Map.of(
        "queue",
        priorityQueue,
        "reason",
        payload.get("execution_reason").stringValue(),
        "seconds",
        payload.get("max_duration_seconds").intValue());
  }

  private record Reply(int status, JsonNode body) {}

  private Reply postCollect(String path, int expected) throws Exception {
    var response =
        mvc.perform(post(path + "/collect").header("Authorization", "Bearer manual-flow"))
            .andExpect(status().is(expected))
            .andReturn()
            .getResponse();
    return new Reply(
        response.getStatus(),
        expected == 404 ? json.nullNode() : json.readTree(response.getContentAsByteArray()));
  }

  private UUID requestId(Reply response, UUID project) {
    assertThat(response.body().get("status").stringValue()).isEqualTo("ACCEPTED");
    var request = UUID.fromString(response.body().get("job_id").stringValue());
    assertThat(
            db.sql(
                    "SELECT job_type='MANUAL' AND status='RUNNING' FROM job WHERE job_id=? AND project_id=?")
                .params(request, project)
                .query(Boolean.class)
                .single())
        .isTrue();
    return request;
  }

  boolean linked(UUID job, UUID execution, UUID link) {
    return db.sql(
            """
            SELECT EXISTS(SELECT 1 FROM job_execution_link
              WHERE request_job_id=? AND collection_job_id=? AND project_source_id=?)
            """)
        .params(job, execution, link)
        .query(Boolean.class)
        .single();
  }

  private boolean queued(UUID job, UUID link) {
    return db.sql(
            "SELECT status='QUEUED' FROM job_project_result WHERE job_id=? AND project_source_id=?")
        .params(job, link)
        .query(Boolean.class)
        .single();
  }

  int collections(UUID source) {
    return db.sql("SELECT count(*) FROM job WHERE job_type='COLLECTION' AND source_id=?")
        .param(source)
        .query(Integer.class)
        .single();
  }

  private UUID running(UUID source, UUID link) {
    var job = UUID.randomUUID();
    db.sql(
            """
            INSERT INTO job(job_id,job_type,status,source_id,started_at)
            VALUES(?,'COLLECTION','RUNNING',?,clock_timestamp())
            """)
        .params(job, source)
        .update();
    db.sql("INSERT INTO job_project_result(job_id,project_source_id,status) VALUES(?,?,'RUNNING')")
        .params(job, link)
        .update();
    return job;
  }

  public UUID source(JsonNode example) {
    var source = UUID.randomUUID();
    var navigation = example.get("navigation");
    db.sql(
            """
            INSERT INTO shared_source(source_id,list_url,navigation_revision,list_navigation_rules,status)
            VALUES(?,?,?,CAST(? AS jsonb),'ACTIVE')
            """)
        .params(
            source,
            navigation.get("list_url").stringValue(),
            example.get("navigation_revision").intValue(),
            navigation.toString())
        .update();
    return source;
  }

  public UUID project(UUID owner) {
    var id = UUID.randomUUID();
    db.sql(
            """
            INSERT INTO project(project_id,owner_id,name,collection_purpose,email_enabled,status)
            VALUES(?,?,'test','notices',false,'ACTIVE')
            """)
        .params(id, owner)
        .update();
    return id;
  }

  public UUID connect(UUID project, UUID source, JsonNode example) {
    var link = UUID.randomUUID();
    var target = example.get("projects").get(0);
    var connector = target.get("field_connectors").get(0);
    int revision = target.get("connector_revision").intValue();
    db.sql(
            """
            INSERT INTO project_source(project_source_id,project_id,source_id,submitted_list_url,status,connector_revision)
            VALUES(?,?,?,?,'ACTIVE',?)
            """)
        .params(
            link,
            project,
            source,
            example.get("navigation").get("list_url").stringValue(),
            revision)
        .update();
    db.sql(
            """
            INSERT INTO field_connector(project_source_id,schema_version,field_id,connector_revision,location,selector,
              extract_type,parser_code) VALUES(?,1,?,?,?,?,?,?)
            """)
        .params(
            link,
            UUID.fromString(connector.get("field_id").stringValue()),
            revision,
            connector.get("location").stringValue(),
            connector.get("selector").stringValue(),
            connector.get("extract").get("type").stringValue(),
            connector.get("parser").get("code").stringValue())
        .update();
    return link;
  }
}
