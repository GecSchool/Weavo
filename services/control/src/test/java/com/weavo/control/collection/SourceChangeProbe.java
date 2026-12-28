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
    boolean unpublic = in.path("unpublished").asBoolean() || in.has("choice");
    int version = unpublic ? 1 : in.path("active").asInt(2);
    var publication =
        json.createObjectNode().put("schema_version", version).put("schema_metadata_revision", 1);
    publication.set("schema", schema);
    if (unpublic) {
      when(inputs.publishedSchema(project)).thenThrow(new CollectionInputs.NoPublishedSchema());
      when(inputs.preparedV1(project)).thenReturn(publication.put("is_public", false));
    } else when(inputs.publishedSchema(project)).thenReturn(publication);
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
    if (unpublic)
      db.sql("UPDATE project SET status='NEEDS_REVIEW' WHERE project_id=?").param(project).update();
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
    var links = new ArrayList<>(List.of(link));
    if (unpublic) preparedHistory(project, initial, in.has("choice"));

    if (in.path("message").asText("").equals("dataset-update-sources-result")
        && in.path("retain").asBoolean(true)) {
      var retained = UUID.randomUUID();
      db.sql(
              "INSERT INTO project_source(project_source_id,project_id,source_id,submitted_list_url,status,connector_revision) VALUES(?,?,?,?,'ACTIVE',2)")
          .params(retained, project, source, url)
          .update();
      db.sql(
              """
              INSERT INTO field_connector(project_source_id,schema_version,field_id,connector_revision,location,selector,extract_type,parser_code)
              SELECT ?,schema_version,field_id,connector_revision,location,selector,extract_type,parser_code FROM field_connector WHERE project_source_id=?
              """)
          .params(retained, link)
          .update();
      links.add(retained);
    }
    if (unpublic)
      db.sql("UPDATE project_source SET status=? WHERE project_id=?")
          .params(in.has("choice") ? "APPLYING" : "NEEDS_REVIEW", project)
          .update();
    String path = "/control/v1/projects/" + project;
    boolean metadata = in.path("message").asText("").equals("dataset-update-metadata-result");
    var start =
        request(
            post(path + "/analyses")
                .content(
                    json.writeValueAsString(
                        Map.of(
                            "mode",
                            metadata ? "schema_revision" : "source_attachment",
                            "project_source_ids",
                            links))),
            202);
    var analysis = UUID.fromString(start.path("analysis_id").stringValue());
    var candidate = path + "/analyses/" + analysis;
    if (metadata) return metadata(in, project, link, analysis, candidate, version, start, field);
    if (in.has("active")) {
      var current = request(get(path + "/schema"), 200);
      assertThat(current.get("fields")).isEqualTo(schema.get("fields"));
      return Map.of("schemaVersion", current.get("schema_version").intValue());
    }
    boolean remove =
        in.has("deleted")
            || in.has("responses")
            || in.has("deleteOnly")
            || in.has("message")
            || in.has("choice")
            || in.has("deleting");
    if (remove) return remove(in, project, link, analysis, config, version, path, candidate);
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
    validateAddition(project, analysis, target, job, 2, config, newUrl);
    var change = open(project, candidate, 2, unpublic);
    var collection = child(change, "collection.execute");
    boolean failed = in.path("failed").asBoolean();
    var write = collect(collection, target, version, failed);
    close(
        project, change, failed ? 19L : 20L, failed ? Map.of() : Map.of(target, write), null, null);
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

  private Object remove(
      JsonNode in,
      UUID project,
      UUID link,
      UUID analysis,
      JsonNode config,
      int version,
      String path,
      String candidate)
      throws Exception {
    when(inputs.deletionCount(project, link)).thenReturn(in.path("impact").asLong(4));
    if (in.has("responses"))
      when(inputs.deletionCount(project, link))
          .thenThrow(new IllegalStateException("503"))
          .thenReturn(in.get("impact").longValue());
    var marked =
        request(
            delete(path + "/sources/" + link)
                .queryParam("analysis_id", analysis.toString())
                .queryParam("expected_revision", "1"),
            200);
    int revision = marked.get("candidate_revision").intValue();
    if (in.has("choice")) {
      var blocked =
          request(
              post(candidate + "/approve")
                  .content(json.createObjectNode().put("candidate_revision", revision).toString()),
              409);
      assertThat(blocked.at("/error/code").stringValue()).isEqualTo("PREVIOUS_CHANGE_PENDING");
      var view = request(get(candidate), 200);
      return Map.of(
          "canEdit",
          view.path("source_removal_preview").isObject(),
          "canApprove",
          view.path("approval_block").isNull(),
          "outbox",
          outbox(analysis));
    }
    var preview = request(get(candidate), 200).at("/source_removal_preview/sources/0");
    if (in.has("deleted"))
      return Map.of(
          "removed",
          active(link) ? 0 : 1,
          "displayCount",
          preview.get("record_count").longValue(),
          "outbox",
          outbox(analysis));
    if (in.has("responses")) {
      var retry = request(get(candidate), 200).at("/source_removal_preview/sources/0");
      assertThat(preview.get("status").stringValue()).isEqualTo("UNAVAILABLE");
      assertThat(retry.get("status").stringValue()).isEqualTo("READY");
      var observation = new LinkedHashMap<String, Object>();
      observation.put(
          "firstCount",
          preview.get("record_count").isNull() ? null : preview.get("record_count").longValue());
      observation.put("retryCount", retry.get("record_count").longValue());
      observation.put("removed", active(link) ? 0 : 1);
      return observation;
    }
    var additions = new ArrayList<UUID>();
    for (int i = 0; i < in.path("adding").asInt(0); i++) {
      String url = "https://addition" + i + ".example/list";
      var added =
          request(
              post(path + "/sources")
                  .content(
                      json.createObjectNode()
                          .put("analysis_id", analysis.toString())
                          .put("expected_revision", revision)
                          .put("list_url", url)
                          .toString()),
              201);
      var id = UUID.fromString(added.get("project_source_id").stringValue());
      revision = added.get("candidate_revision").intValue();
      validateAddition(
          project,
          analysis,
          id,
          UUID.fromString(added.get("job_id").stringValue()),
          revision,
          config,
          url);
      additions.add(id);
    }
    boolean unpublic = in.path("unpublished").asBoolean();
    var change = open(project, candidate, revision, unpublic);
    var queued = children(change, "collection.execute");
    if (in.has("deleteOnly")) {
      assertThat(active(link)).isTrue();
      return Map.of(
          "operation",
          child(change, "dataset.apply", "UPDATE_SOURCES").at("/payload/operation").stringValue(),
          "collections",
          queued.size());
    }
    if (in.has("deleting")) {
      var succeeded = new LinkedHashMap<UUID, ObjectNode>();
      int count = 0;
      for (var crawl : queued) {
        var id = UUID.fromString(crawl.at("/payload/projects/0/project_source_id").stringValue());
        boolean fail = count++ >= in.path("success").intValue();
        var result = collect(crawl, id, version, fail);
        if (!fail) succeeded.put(id, result);
      }
      assertThat(
              db.sql(
                      "SELECT count(*) FROM outbox JOIN job USING(job_id) WHERE parent_job_id=? AND payload->'payload'->>'operation'='UPDATE_SOURCES'")
                  .param(change)
                  .query(Integer.class)
                  .single())
          .isZero();
      close(project, change, 20L, succeeded, null, null);
      return Map.of(
          "deletions",
          active(link) ? 0 : 1,
          "successfulAdditions",
          additions.stream().filter(this::active).count());
    }
    var write = child(change, "dataset.apply", "UPDATE_SOURCES");
    var result = Messages.resultFor(write, in.get("message").stringValue());
    var payload = (ObjectNode) result.get("payload");
    payload
        .put("project_id", project.toString())
        .put("change_job_id", change.toString())
        .put("schema_version", version);
    if (unpublic) {
      assertThat(write.at("/payload/expected_schema_version").isNull()).isTrue();
      assertThat(write.at("/payload/final_project_source_ids").size())
          .isEqualTo(in.path("retain").asBoolean() ? 1 : 0);
      payload
          .putNull("schema_version")
          .putNull("dataset_revision")
          .putArray("active_project_source_ids");
    } else payload.set("active_project_source_ids", write.at("/payload/final_project_source_ids"));
    assertThat(ends.receive(result)).isEqualTo(InitialAnalysisResults.Outcome.ACCEPTED);
    assertThat(ends.receive(result)).isEqualTo(InitialAnalysisResults.Outcome.DUPLICATE);
    close(
        project,
        change,
        unpublic ? null : payload.get("dataset_revision").longValue(),
        Map.of(),
        write,
        link);
    if (unpublic) {
      var next =
          db.sql("SELECT current_job_id FROM project WHERE project_id=?")
              .param(project)
              .query((r, n) -> r.getObject(1, UUID.class))
              .optional();
      if (in.path("retain").asBoolean()) {
        var command = child(next.orElseThrow(), "dataset.apply", "BEGIN_CHANGE").get("payload");
        assertThat(command.path("change_type").stringValue()).isEqualTo("INITIAL");
        assertThat(command.path("expected_schema_version").isNull()).isTrue();
        assertThat(command.path("target_project_source_ids").size()).isOne();
      } else assertThat(next).isEmpty();
    }
    assertThat(active(link)).isFalse();
    return Map.of(
        "datasetRevision",
        payload.path("dataset_revision").asLong(0L),
        "activeSources",
        db.sql("SELECT count(*) FROM project_source WHERE project_id=? AND status='ACTIVE'")
            .param(project)
            .query(Integer.class)
            .single());
  }

  private List<String> outbox(UUID analysis) {
    return db.sql("SELECT message_type FROM outbox JOIN job USING(job_id) WHERE analysis_id=?")
        .param(analysis)
        .query(String.class)
        .list();
  }

  private Object metadata(
      JsonNode in,
      UUID project,
      UUID link,
      UUID analysis,
      String candidate,
      int version,
      JsonNode start,
      JsonNode field)
      throws Exception {
    var job = UUID.fromString(start.get("job_id").stringValue());
    var event = Messages.example("analysis.completed");
    event.put("job_id", job.toString());
    var payload = (ObjectNode) event.get("payload");
    payload
        .put("project_id", project.toString())
        .put("analysis_id", analysis.toString())
        .put("revision", 1)
        .put("purpose", "REVALIDATE")
        .putNull("recommendation_sample_count");
    payload.set("candidate", command(job).at("/payload/current_candidate"));
    var row = (ObjectNode) payload.at("/source_results/0");
    row.put("project_source_id", link.toString()).putNull("intermediate_ref");
    var attempt = UUID.fromString(payload.get("attempt_id").stringValue());
    var key =
        "analysis/"
            + analysis
            + "/revisions/1/"
            + link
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
            .put("project_source_id", link.toString())
            .put("analysis_id", analysis.toString())
            .put("revision", 1);
    when(objects.read(any(), eq(key))).thenReturn(sample);
    leases.claim("ANALYSIS", job, attempt);
    assertThat(edits.receive(event)).isEqualTo(InitialAnalysisResults.Outcome.ACCEPTED);
    var patch = json.createObjectNode().put("expected_revision", 1);
    patch
        .putArray("fields")
        .addObject()
        .put("field_id", field.get("field_id").stringValue())
        .put("display_name", "공지 제목");
    var edited = request(patch(candidate + "/candidate").content(patch.toString()), 200);
    var approval =
        json.createObjectNode()
            .put("candidate_revision", edited.get("candidate_revision").intValue());
    var approved = request(post(candidate + "/approve").content(approval.toString()), 202);
    var write = command(UUID.fromString(approved.get("job_id").stringValue()));
    assertThat(write.at("/payload/operation").stringValue()).isEqualTo("UPDATE_SCHEMA_METADATA");
    assertThat(request(post(candidate + "/approve").content(approval.toString()), 202))
        .isEqualTo(approved);
    var result = Messages.resultFor(write, in.get("message").stringValue());
    var data = (ObjectNode) result.get("payload");
    data.put("project_id", project.toString())
        .put("schema_version", version)
        .put("metadata_revision", 1);
    data.putArray("active_project_source_ids").add(link.toString());
    assertThat(ends.receive(result)).isEqualTo(InitialAnalysisResults.Outcome.STALE);
    data.put("metadata_revision", 2);
    assertThat(ends.receive(result)).isEqualTo(InitialAnalysisResults.Outcome.ACCEPTED);
    assertThat(ends.receive(result)).isEqualTo(InitialAnalysisResults.Outcome.DUPLICATE);
    var prepared =
        db.sql(
                "SELECT count(*) FROM outbox JOIN job USING(job_id) WHERE analysis_id=? AND message_type='schema.prepare'")
            .param(analysis)
            .query(Integer.class)
            .single();
    assertThat(prepared).isZero();
    return Map.of(
        "schemaVersionChanged",
        version != write.at("/payload/expected_schema_version").intValue(),
        "collections",
        db.sql(
                "SELECT count(*) FROM outbox JOIN job USING(job_id) WHERE analysis_id=? AND message_type='collection.execute'")
            .param(analysis)
            .query(Integer.class)
            .single());
  }

  private void validateAddition(
      UUID project,
      UUID analysis,
      UUID target,
      UUID job,
      int revision,
      JsonNode config,
      String newUrl)
      throws Exception {
    var command = command(job);
    var event = Messages.example("analysis.completed");
    var payload = (ObjectNode) event.get("payload");
    var attempt = UUID.fromString(payload.get("attempt_id").stringValue());
    event.put("job_id", job.toString());
    payload
        .put("analysis_id", analysis.toString())
        .put("project_id", project.toString())
        .put("purpose", "ADD_SOURCE")
        .put("revision", revision)
        .putNull("recommendation_sample_count");
    var proposed = (ObjectNode) command.at("/payload/current_candidate").deepCopy();
    // The ADD_SOURCE worker returns the same published fields through a Java record.
    for (var field : proposed.at("/schema/fields")) {
      if (!field.has("recommendation_reason"))
        ((ObjectNode) field).putNull("recommendation_reason");
    }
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
            + "/revisions/"
            + revision
            + "/"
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
            .put("revision", revision);
    when(objects.read(any(), eq(key))).thenReturn(sample);
    leases.claim("ANALYSIS", job, attempt);
    var changed = event.deepCopy();
    ((ObjectNode) changed.at("/payload/candidate/schema/fields/0")).put("type", "number");
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> edits.receive(changed))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(edits.receive(event)).isEqualTo(InitialAnalysisResults.Outcome.ACCEPTED);
    var view = request(get("/control/v1/projects/" + project + "/analyses/" + analysis), 200);
    assertThat(view.path("validation_status").asString()).isEqualTo("PASSED");
    assertThat(view.at("/rule_changes/entries").valueStream())
        .anySatisfy(change -> {
          assertThat(change.path("project_source_id").asString()).isEqualTo(target.toString());
          assertThat(change.path("kind").asString()).isEqualTo("ADDED");
        });
  }

  private UUID open(UUID project, String candidate, int revision, boolean unpublic)
      throws Exception {
    var approval =
        request(
            post(candidate + "/approve")
                .content(json.createObjectNode().put("candidate_revision", revision).toString()),
            202);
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
    if (unpublic) data.putNull("dataset_revision");
    assertThat(changes.receive(opened)).isEqualTo(InitialAnalysisResults.Outcome.ACCEPTED);
    return change;
  }

  private ObjectNode collect(ObjectNode command, UUID target, int version, boolean failed) {
    var collection = command;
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
    var completion = RevisionProbe.completion(write, failed ? 0 : 1);
    if (!failed) ((ObjectNode) completion.get("payload")).put("dataset_revision", 20);
    assertThat(appends.receive(completion)).isEqualTo(InitialAnalysisResults.Outcome.ACCEPTED);
    return write;
  }

  private void close(
      UUID project,
      UUID change,
      Long datasetRevision,
      Map<UUID, ObjectNode> writes,
      ObjectNode removal,
      UUID removed) {
    var end = child(change, "dataset.apply");
    var closed = Messages.resultFor(end, "dataset-end-result");
    var finalBody = (ObjectNode) closed.get("payload");
    finalBody
        .put("project_id", project.toString())
        .put("change_job_id", change.toString())
        .put("dataset_revision", datasetRevision);
    finalBody.set("disposition", end.at("/payload/disposition"));
    var committed = finalBody.putArray("committed_appends");
    writes.forEach((target, write) ->
        committed
            .addObject()
            .put("project_source_id", target.toString())
            .set("job_id", write.get("job_id")));
    if (removal != null)
      finalBody
          .putArray("committed_deletions")
          .addObject()
          .put("project_source_id", removed.toString())
          .set("job_id", removal.get("job_id"));
    assertThat(ends.receive(closed)).isEqualTo(InitialAnalysisResults.Outcome.ACCEPTED);
    assertThat(ends.receive(closed)).isEqualTo(InitialAnalysisResults.Outcome.DUPLICATE);
  }

  private List<ObjectNode> children(UUID parent, String command) {
    return db.sql(
            "SELECT payload::text FROM outbox JOIN job USING(job_id) WHERE parent_job_id=? AND message_type=? ORDER BY job_id")
        .params(parent, command)
        .query((r, n) -> (ObjectNode) json.readTree(r.getString(1)))
        .list();
  }

  private ObjectNode child(UUID parent, String type, String operation) {
    return (ObjectNode)
        json.readTree(
            db.sql(
                    "SELECT payload::text FROM outbox JOIN job USING(job_id) WHERE parent_job_id=? AND message_type=? AND outbox.payload->'payload'->>'operation'=?")
                .params(parent, type, operation)
                .query(String.class)
                .single());
  }

  private void preparedHistory(UUID project, JsonNode initial, boolean pending) {
    var analysis = UUID.randomUUID();
    var change = UUID.randomUUID();
    db.sql(
            "INSERT INTO analysis(analysis_id,project_id,mode,current_revision,status) VALUES(?,?,'INITIAL',1,'APPROVED')")
        .params(analysis, project)
        .update();
    db.sql(
            "INSERT INTO job(job_id,project_id,analysis_id,job_type,status) VALUES(?,?,?,'CHANGE',?)")
        .params(change, project, analysis, pending ? "RUNNING" : "FAILED")
        .update();
    db.sql(
            """
            INSERT INTO approved_change(change_job_id,project_id,analysis_id,candidate_revision,candidate_settings,approved_samples,end_confirmed_at)
            VALUES(?,?,?,1,CAST(? AS jsonb),'[]',CASE WHEN ? THEN NULL ELSE clock_timestamp() END)
            """)
        .params(change, project, analysis, initial.toString(), pending)
        .update();
    db.sql(
            """
            INSERT INTO job(job_id,project_id,analysis_id,parent_job_id,job_type,status,ingestion_result)
            VALUES(?,?,?,?,'SCHEMA_PREPARE','SUCCEEDED','{"schema_version":1}')
            """)
        .params(UUID.randomUUID(), project, analysis, change)
        .update();
    if (pending)
      db.sql(
              "UPDATE project SET status='APPLYING',current_job_id=?,current_analysis_id=? WHERE project_id=?")
          .params(change, analysis, project)
          .update();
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
