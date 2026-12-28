package com.weavo.control.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.weavo.control.analysis.application.*;
import com.weavo.control.analysis.infrastructure.AnalysisObjects;
import com.weavo.control.collection.application.*;
import com.weavo.control.collection.infrastructure.CollectionInputs;
import com.weavo.control.job.application.WorkerLeases;
import com.weavo.testing.Messages;
import com.weavo.testing.StorageExamples;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.*;
import tools.jackson.databind.node.ObjectNode;

public record SourceChangeProbe(
    JdbcClient db,
    ObjectMapper json,
    MockMvc mvc,
    TransactionTemplate transactions,
    UUID owner,
    CollectionInputs inputs,
    AnalysisObjects objects,
    WorkerLeases leases,
    CandidateEditResults edits,
    InitialChangeResults changes,
    CollectionResults collections,
    AppendResults appends,
    InitialEndResults ends,
    String bucket) {

  public Object observe(JsonNode in) {
    return transactions.execute(tx -> {
      tx.setRollbackOnly();
      try {
        return exercise(in);
      } catch (Exception failure) {
        throw new AssertionError(failure);
      }
    });
  }

  private JsonNode request(MockHttpServletRequestBuilder request, int status) throws Exception {
    var response =
        mvc.perform(
                request
                    .header("Authorization", "Bearer recheck-flow")
                    .contentType("application/json"))
            .andReturn()
            .getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    return json.readTree(response.getContentAsByteArray());
  }

  private Object exercise(JsonNode in) throws Exception {
    var project = UUID.randomUUID();
    var link = UUID.randomUUID();
    var source = UUID.randomUUID();
    var initial = Messages.example("analysis.completed").at("/payload/candidate");
    var schema = initial.get("schema").deepCopy();
    var field = (ObjectNode) schema.at("/fields/0");
    field.put("display_order", 0).putNull("description");
    field.remove("recommendation_reason");
    int version = in.path("active").asInt(2);
    var publication =
        json.createObjectNode().put("schema_version", version).put("schema_metadata_revision", 1);
    publication.set("schema", schema);
    when(inputs.publishedSchema(project)).thenReturn(publication);
    db.sql(
            "INSERT INTO project(project_id,owner_id,name,collection_purpose,email_enabled,status) VALUES(?,?,'test','notice',false,'ACTIVE')")
        .params(project, owner)
        .update();
    var config = initial.at("/source_configs/0");
    var nav = config.get("navigation");
    var url = nav.get("list_url").stringValue();
    db.sql(
            "INSERT INTO shared_source(source_id,list_url,navigation_revision,list_navigation_rules,status) VALUES(?,?,1,CAST(? AS jsonb),'ACTIVE')")
        .params(source, url, nav.toString())
        .update();
    db.sql(
            "INSERT INTO project_source(project_source_id,project_id,source_id,submitted_list_url,status,connector_revision) VALUES(?,?,?,?,'ACTIVE',2)")
        .params(link, project, source, url)
        .update();
    var connector = config.at("/field_connectors/0");
    db.sql(
            """
            INSERT INTO field_connector(project_source_id,schema_version,field_id,connector_revision,location,selector,extract_type,parser_code)
            VALUES(?,?,?,2,'LIST',?,'TEXT',?)
            """)
        .params(
            link,
            version,
            UUID.fromString(field.get("field_id").stringValue()),
            connector.get("selector").stringValue(),
            connector.at("/parser/code").stringValue())
        .update();
    String path = "/control/v1/projects/" + project;
    var start =
        request(
            post(path + "/analyses")
                .content(
                    json.writeValueAsString(
                        Map.of("mode", "source_attachment", "project_source_ids", List.of(link)))),
            202);
    var analysis = UUID.fromString(start.path("analysis_id").stringValue());
    var candidate = path + "/analyses/" + analysis;
    if (in.has("active")) {
      var current = request(get(path + "/schema"), 200);
      assertThat(current.get("fields")).isEqualTo(schema.get("fields"));
      return Map.of("schemaVersion", current.get("schema_version").intValue());
    }
    int current = in.path("current").asInt(1);
    if (current != 1)
      db.sql("UPDATE analysis SET current_revision=? WHERE analysis_id=?")
          .params(current, analysis)
          .update();
    String newUrl = in.path("url").asText("https://new.example/list");
    var add =
        json.createObjectNode()
            .put("analysis_id", analysis.toString())
            .put("expected_revision", in.path("expected").asInt(current))
            .put("list_url", newUrl);
    var added = request(post(path + "/sources").content(add.toString()), 201);
    request(post(path + "/sources").content(add.toString()), 409);
    var target = UUID.fromString(added.path("project_source_id").stringValue());
    var job = UUID.fromString(added.path("job_id").stringValue());
    var command = command(job);
    assertThat(command.at("/payload/sources/0/project_source_id").stringValue())
        .isEqualTo(target.toString());
    assertThat(command.at("/payload/current_candidate/schema")).isEqualTo(schema);
    assertThat(
            db.sql("SELECT count(*) FROM project_source WHERE project_id=?")
                .param(project)
                .query(Integer.class)
                .single())
        .isEqualTo(2);
    if (in.has("url")) {
      return Map.of(
          "revision",
          added.get("candidate_revision").intValue(),
          "purpose",
          command.at("/payload/purpose").stringValue(),
          "outbox",
          db.sql("SELECT message_type FROM outbox JOIN job USING(job_id) WHERE analysis_id=?")
              .param(analysis)
              .query(String.class)
              .list(),
          "activeChanged",
          !active(link) || active(target));
    }
    var event = Messages.example("analysis.completed");
    var payload = (ObjectNode) event.get("payload");
    var attempt = UUID.fromString(payload.get("attempt_id").stringValue());
    event.put("job_id", job.toString());
    payload
        .put("analysis_id", analysis.toString())
        .put("project_id", project.toString())
        .put("purpose", "ADD_SOURCE")
        .put("revision", 2)
        .putNull("recommendation_sample_count");
    var proposed = (ObjectNode) command.at("/payload/current_candidate").deepCopy();
    var newConfig = (ObjectNode) config.deepCopy();
    newConfig.put("project_source_id", target.toString()).put("connector_revision", 1);
    ((ObjectNode) newConfig.get("navigation")).put("list_url", newUrl);
    proposed.withArray("source_configs").add(newConfig);
    payload.set("candidate", proposed);
    var row = (ObjectNode) payload.at("/source_results/0");
    row.put("project_source_id", target.toString()).putNull("intermediate_ref");
    var key =
        "analysis/"
            + analysis
            + "/revisions/2/"
            + target
            + "/"
            + job
            + "/"
            + attempt
            + "/sample.json";
    ((ObjectNode) row.get("sample_ref")).put("key", key);
    var sample =
        StorageExamples.samples()
            .getFirst()
            .put("project_id", project.toString())
            .put("project_source_id", target.toString())
            .put("analysis_id", analysis.toString())
            .put("revision", 2);
    when(objects.read(any(), eq(key))).thenReturn(sample);
    leases.claim("ANALYSIS", job, attempt);
    assertThat(edits.receive(event)).isEqualTo(InitialAnalysisResults.Outcome.ACCEPTED);
    var approval = request(post(candidate + "/approve").content("{\"candidate_revision\":2}"), 202);
    var change = UUID.fromString(approval.get("job_id").stringValue());
    var begin = child(change, "dataset.apply");
    var opened = Messages.resultFor(begin, "dataset-end-result");
    var data = (ObjectNode) opened.get("payload");
    data.put("project_id", project.toString())
        .put("change_job_id", change.toString())
        .put("operation", "BEGIN_CHANGE")
        .put("change_state", "OPEN")
        .putNull("disposition")
        .put("dataset_revision", 19)
        .putArray("committed_appends");
    assertThat(changes.receive(opened)).isEqualTo(InitialAnalysisResults.Outcome.ACCEPTED);
    var collection = child(change, "collection.execute");
    var collectionId = UUID.fromString(collection.get("job_id").stringValue());
    var targetInfo = collection.at("/payload/projects/0");
    assertThat(targetInfo.get("project_source_id").stringValue()).isEqualTo(target.toString());
    assertThat(targetInfo.get("schema_version").intValue()).isEqualTo(version);
    assertThat(targetInfo.get("collection_mode").stringValue()).isEqualTo("FULL");
    var fixture =
        new CollectionResultProbe(db, json, transactions, null, leases, collections, bucket);
    var options = json.createObjectNode();
    options.putArray("canIngest").add(true);
    var result = fixture.completed(collection, options);
    var body = (ObjectNode) result.get("payload");
    for (var k : List.of("source_id", "navigation_revision"))
      body.set(k, collection.at("/payload/" + k));
    for (var k : List.of("project_id", "project_source_id", "schema_version", "connector_revision"))
      ((ObjectNode) body.at("/project_results/0")).set(k, targetInfo.get(k));
    leases.claim("COLLECTION", collectionId, UUID.fromString(body.get("attempt_id").stringValue()));
    assertThat(collections.receive(result)).isEqualTo(InitialAnalysisResults.Outcome.ACCEPTED);
    var write = child(collectionId, "ingestion.execute");
    boolean failed = in.path("failed").asBoolean();
    var completion = RevisionProbe.completion(write, failed ? 0 : 1);
    if (!failed) ((ObjectNode) completion.get("payload")).put("dataset_revision", 20);
    assertThat(appends.receive(completion)).isEqualTo(InitialAnalysisResults.Outcome.ACCEPTED);
    var end = child(change, "dataset.apply");
    var closed = Messages.resultFor(end, "dataset-end-result");
    var finalBody = (ObjectNode) closed.get("payload");
    finalBody
        .put("project_id", project.toString())
        .put("change_job_id", change.toString())
        .put("dataset_revision", failed ? 19 : 20);
    finalBody.set("disposition", end.at("/payload/disposition"));
    var committed = finalBody.putArray("committed_appends");
    if (!failed)
      committed
          .addObject()
          .put("project_source_id", target.toString())
          .put("job_id", write.get("job_id").stringValue());
    assertThat(ends.receive(closed)).isEqualTo(InitialAnalysisResults.Outcome.ACCEPTED);
    assertThat(active(link)).isTrue();
    assertThat(active(target)).isEqualTo(!failed);
    if (failed) return Map.of("activeChanged", !active(link), "newSourceActive", active(target));
    return Map.of(
        "reason",
        collection.at("/payload/execution_reason").stringValue(),
        "mode",
        write.at("/payload/mode").stringValue(),
        "collectionCount",
        collection.at("/payload/projects").size());
  }

  private boolean active(UUID link) {
    return db.sql("SELECT status='ACTIVE' FROM project_source WHERE project_source_id=?")
        .param(link)
        .query(Boolean.class)
        .single();
  }

  private ObjectNode child(UUID parent, String type) {
    return (ObjectNode)
        json.readTree(
            db.sql(
                    "SELECT payload::text FROM outbox JOIN job USING(job_id) WHERE parent_job_id=? AND message_type=? ORDER BY (payload->'payload'->>'operation'='END_CHANGE') DESC NULLS LAST,created_at DESC LIMIT 1")
                .params(parent, type)
                .query(String.class)
                .single());
  }

  private ObjectNode command(UUID job) {
    return (ObjectNode)
        json.readTree(
            db.sql("SELECT payload::text FROM outbox WHERE job_id=?")
                .param(job)
                .query(String.class)
                .single());
  }
}
