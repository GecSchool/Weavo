package com.weavo.control.analysis;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.weavo.control.analysis.application.*;
import com.weavo.control.analysis.infrastructure.AnalysisObjects;
import com.weavo.control.job.application.WorkerLeases;
import com.weavo.testing.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.*;
import tools.jackson.databind.node.*;

public record CandidateEditProbe(
    JdbcClient db,
    MockMvc mvc,
    ObjectMapper json,
    TransactionTemplate tx,
    CandidateEditResults results,
    AnalysisObjects objects,
    WorkerLeases leases,
    UUID owner) {
  public Object observe(JsonNode in) {
    return tx.execute(t -> {
      t.setRollbackOnly();
      try {
        return exercise(in);
      } catch (Exception e) {
        throw new AssertionError(e);
      }
    });
  }

  private record Http(int status, JsonNode data) {}

  private Http call(MockHttpServletRequestBuilder request, JsonNode body) throws Exception {
    request.header("Authorization", "Bearer candidate-edit");
    if (body != null) request.contentType("application/json").content(json.writeValueAsBytes(body));
    var r = mvc.perform(request).andReturn().getResponse();
    return new Http(
        r.getStatus(),
        r.getContentAsByteArray().length == 0
            ? json.nullNode()
            : json.readTree(r.getContentAsByteArray()));
  }

  private Object exercise(JsonNode in) throws Exception {
    var event = Messages.example("analysis.completed");
    var p = (ObjectNode) event.get("payload");
    var project = UUID.fromString(p.get("project_id").stringValue());
    var analysis = UUID.fromString(p.get("analysis_id").stringValue());
    var row = (ObjectNode) p.get("source_results").get(0);
    var source = UUID.fromString(row.get("project_source_id").stringValue());
    var c = (ObjectNode) p.get("candidate").deepCopy();
    var field = (ObjectNode) c.get("schema").get("fields").get(0);
    field.put("display_order", 0);
    if (in.has("edited")) field.put("display_name", in.get("edited").stringValue());
    boolean retry = in.has("retry") || in.has("requested") || in.has("message");
    int rev = in.path("requested").asInt(in.path("current").asInt(1));
    db.sql(
            "INSERT INTO project(project_id,owner_id,name,collection_purpose,email_enabled,status,current_analysis_id) VALUES (?,?,'test','test',false,'AWAITING_APPROVAL',?)")
        .params(project, owner, analysis)
        .update();
    db.sql(
            "INSERT INTO analysis(analysis_id,project_id,mode,current_revision,candidate_settings,status) VALUES(?,?,'INITIAL',?,CAST(? AS jsonb),'READY')")
        .params(analysis, project, rev, c.toString())
        .update();
    db.sql(
            "INSERT INTO project_source(project_source_id,project_id,submitted_list_url,status) VALUES(?,?,'https://school.example/notices','PENDING')")
        .params(source, project)
        .update();
    UUID originalJob = UUID.randomUUID();
    db.sql(
            "INSERT INTO job(job_id,project_id,analysis_id,job_type,status) VALUES(?,?,?,'ANALYSIS','SUCCEEDED')")
        .params(originalJob, project, analysis)
        .update();
    db.sql(
            "INSERT INTO source_validation(analysis_id,candidate_revision,project_source_id,validation_status,result_status,sample_ref,sample_revision,result_job_id,result_attempt_id) VALUES(?,?,?,?,?,CAST(? AS jsonb),?,?,?)")
        .params(
            analysis,
            rev,
            source,
            retry ? "FAILED" : "PASSED",
            retry ? "FAILED" : "SUCCEEDED",
            row.get("sample_ref").toString(),
            rev,
            originalJob,
            UUID.randomUUID())
        .update();
    String url = "/control/v1/projects/" + project + "/analyses/" + analysis;
    if (in.has("validated") && !in.has("change"))
      return approval(in, project, analysis, source, originalJob, url, rev);
    var body = json.createObjectNode().put("expected_revision", in.path("expected").asInt(rev));
    var originalSample = row.get("sample_ref");
    if (in.has("failed") || in.has("message") || in.has("exclude")) {
      var other = UUID.randomUUID();
      db.sql(
              "INSERT INTO project_source(project_source_id,project_id,submitted_list_url,status) VALUES(?,?,'https://other.example','PENDING')")
          .params(other, project)
          .update();
      db.sql(
              "INSERT INTO source_validation(analysis_id,candidate_revision,project_source_id,validation_status,result_status) VALUES(?,?,?,?,?)")
          .params(
              analysis,
              rev,
              other,
              in.has("message") ? "PASSED" : "FAILED",
              in.has("message") ? "SUCCEEDED" : "FAILED")
          .update();
      if (in.has("exclude")) {
        body.putArray("excluded_project_source_ids").add(other.toString());
        db.sql(
                "UPDATE source_validation SET validation_status='PENDING' WHERE analysis_id=? AND project_source_id=?")
            .params(analysis, source)
            .update();
        var response = call(patch(url + "/candidate"), body);
        assertThat(response.status).as(response.data.toString()).isEqualTo(202);
        assertThat(call(patch(url + "/candidate"), body).status).isEqualTo(409);
        assertThat(revision(analysis)).isEqualTo(rev + 1);
        var job =
            db.sql("SELECT job_id FROM job WHERE analysis_id=? AND status='QUEUED'")
                .param(analysis)
                .query(UUID.class)
                .single();
        var command = command(job);
        assertThat(command.path("purpose").stringValue()).isEqualTo("REVALIDATE");
        var targets =
            command
                .path("sources")
                .valueStream()
                .map(s -> s.path("project_source_id").stringValue())
                .toList();
        var excluded =
            candidate(analysis)
                .path("excluded_project_source_ids")
                .valueStream()
                .map(JsonNode::stringValue)
                .toList();
        assertThat(targets).containsExactly(source.toString());
        assertThat(excluded).containsExactly(other.toString());
        assertThat(complete(event, originalJob, "REVALIDATE", rev, true))
            .isNotEqualTo(InitialAnalysisResults.Outcome.ACCEPTED);
        assertThat(revision(analysis)).isEqualTo(rev + 1);
        return Map.of(
            "validationTargets",
            targets.stream().map(id -> in.path("remaining").get(0).stringValue()).toList(),
            "excluded",
            excluded.stream().map(id -> in.path("exclude").stringValue()).toList(),
            "outbox",
            outbox(analysis));
      }
    }
    if (retry) {
      var first = call(post(url + "/sources/" + source + "/retry"), null);
      assertThat(first.status).isEqualTo(202);
      UUID job = UUID.fromString(first.data.get("job_id").stringValue());
      var command = command(job);
      if (in.has("retry")) {
        var second = call(post(url + "/sources/" + source + "/retry"), null);
        return Map.of(
            "http",
            second.status,
            "sameJob",
            first.data.equals(second.data),
            "outbox",
            outbox(analysis),
            "targets",
            command
                .get("sources")
                .valueStream()
                .map(s ->
                    s.get("project_source_id").asString("").equals(source.toString())
                        ? "A"
                        : "unexpected")
                .toList());
      }
      leases.claim("ANALYSIS", job, UUID.fromString(p.get("attempt_id").stringValue()));
      if (in.path("current").asInt(rev) != rev)
        db.sql("UPDATE analysis SET current_revision=? WHERE analysis_id=?")
            .params(in.get("current").intValue(), analysis)
            .update();
      var outcome = complete(event, job, "RETRY_SOURCE", rev, !in.has("message"));
      if (in.has("message")) {
        assertThat(outcome).isEqualTo(InitialAnalysisResults.Outcome.ACCEPTED);
        boolean excluded =
            candidate(analysis)
                .get("excluded_project_source_ids")
                .valueStream()
                .anyMatch(n -> n.asString("").equals(source.toString()));
        body.putArray("excluded_project_source_ids").add(source.toString());
        var edit = call(patch(url + "/candidate"), body);
        return Map.of(
            "excluded",
            excluded,
            "canExclude",
            edit.status == 200
                && candidate(analysis)
                    .get("excluded_project_source_ids")
                    .valueStream()
                    .anyMatch(n -> source.toString().equals(n.stringValue())));
      }
      if (in.path("current").asInt(rev) != rev)
        return Map.of(
            "revision",
            revision(analysis),
            "merged",
            outcome == InitialAnalysisResults.Outcome.ACCEPTED);
      assertThat(revision(analysis)).isEqualTo(rev + 1);
      return Map.of(
          "displayName",
          candidate(analysis).get("schema").get("fields").get(0).get("display_name").stringValue(),
          "merged",
          outcome == InitialAnalysisResults.Outcome.ACCEPTED);
    }
    var fieldId = field.get("field_id").stringValue();
    if (in.has("lateSample") || in.path("change").asString("").equals("selector")) {
      body.putArray("source_rules")
          .addObject()
          .put("project_source_id", source.toString())
          .putArray("field_connectors")
          .addObject()
          .put("field_id", fieldId)
          .put("selector", ".changed");
      var response = call(patch(url + "/candidate"), body);
      assertThat(response.status).as(response.data.toString()).isEqualTo(202);
      var job =
          db.sql("SELECT job_id FROM job WHERE analysis_id=? AND status='QUEUED'")
              .param(analysis)
              .query(UUID.class)
              .single();
      leases.claim("ANALYSIS", job, UUID.fromString(p.get("attempt_id").stringValue()));
      if (in.has("lateSample")) {
        assertThat(call(post(url + "/cancel"), body.put("expected_revision", rev + 1)).status)
            .isEqualTo(204);
        return Map.of(
            "cancelled",
            db.sql("SELECT status='CANCELLED' FROM analysis WHERE analysis_id=?")
                .param(analysis)
                .query(Boolean.class)
                .single(),
            "adopted",
            complete(event, job, "REVALIDATE", rev + 1, true)
                == InitialAnalysisResults.Outcome.ACCEPTED);
      }
      var view = call(get(url), null);
      assertThat(view.status).isEqualTo(200);
      var observed =
          Map.of(
              "revision",
              revision(analysis),
              "outbox",
              outbox(analysis),
              "purpose",
              command(job).get("purpose").stringValue(),
              "canApprove",
              view.data.get("validation_status").asString("").equals("PASSED"));
      assertThat(complete(event, job, "REVALIDATE", rev + 1, true))
          .isEqualTo(InitialAnalysisResults.Outcome.ACCEPTED);
      assertThat(call(get(url), null).data.get("validation_status").asString(""))
          .isEqualTo("PASSED");
      return observed;
    }
    body.putArray("fields")
        .addObject()
        .put("field_id", fieldId)
        .put(
            in.has("invalid") ? "api_name" : "display_name",
            in.has("invalid") ? "Invalid Name" : "표시 제목");
    var response = call(patch(url + "/candidate"), body);
    if (in.has("invalid") || in.path("expected").asInt(rev) != rev)
      return Map.of("http", response.status, "outbox", outbox(analysis));
    assertThat(response.status).as(response.data.toString()).isEqualTo(200);
    return db.sql(
            "SELECT candidate_revision,sample_ref::text FROM source_validation WHERE analysis_id=? AND candidate_revision=?")
        .params(analysis, rev + 1)
        .query((r, n) ->
            Map.of(
                "revision",
                revision(analysis),
                "validated",
                r.getInt(1),
                "sameSample",
                json.readTree(r.getString(2)).equals(originalSample),
                "outbox",
                outbox(analysis)))
        .single();
  }

  private Object approval(
      JsonNode input,
      UUID project,
      UUID analysis,
      UUID source,
      UUID originalJob,
      String url,
      int rev)
      throws Exception {
    int validated = input.get("validated").intValue();
    db.sql("UPDATE source_validation SET candidate_revision=? WHERE analysis_id=?")
        .params(validated, analysis)
        .update();
    var request = json.createObjectNode().put("candidate_revision", rev);
    assertThat(
            call(
                    post(
                        "/control/v1/projects/"
                            + UUID.randomUUID()
                            + "/analyses/"
                            + analysis
                            + "/approve"),
                    request)
                .status)
        .isEqualTo(404);
    assertThat(
            call(post(url + "/approve"), json.createObjectNode().put("candidate_revision", rev - 1))
                .status)
        .isEqualTo(409);
    if (validated != rev) {
      var rejected = call(post(url + "/approve"), request);
      assertThat(rejected.status).isEqualTo(422);
      return Map.of("approved", rejected.status == 202, "outbox", outbox(analysis));
    }
    UUID priorAnalysis = UUID.randomUUID();
    db.sql(
            "INSERT INTO analysis(analysis_id,project_id,mode,current_revision,status) VALUES(?,?,'INITIAL',1,'READY')")
        .params(priorAnalysis, project)
        .update();
    db.sql(
            "INSERT INTO approved_change(change_job_id,project_id,analysis_id,candidate_revision,candidate_settings,approved_samples) VALUES(?,?,?,1,'{}','[]')")
        .params(originalJob, project, priorAnalysis)
        .update();
    var blocked = call(post(url + "/approve"), request);
    assertThat(blocked.status).isEqualTo(409);
    assertThat(blocked.data.path("error").path("code").stringValue())
        .isEqualTo("PREVIOUS_CHANGE_PENDING");
    assertThat(outbox(analysis)).isEmpty();
    db.sql("UPDATE approved_change SET end_confirmed_at=clock_timestamp() WHERE change_job_id=?")
        .param(originalJob)
        .update();
    var excluded = UUID.randomUUID();
    db.sql(
            "INSERT INTO project_source(project_source_id,project_id,submitted_list_url,status) VALUES(?,?,'https://excluded.example','PENDING')")
        .params(excluded, project)
        .update();
    db.sql(
            "INSERT INTO source_validation(analysis_id,candidate_revision,project_source_id,validation_status,result_status) VALUES(?,?,?,'FAILED','FAILED')")
        .params(analysis, rev, excluded)
        .update();
    assertThat(call(post(url + "/approve"), request).status).isEqualTo(422);
    db.sql(
            "UPDATE analysis SET candidate_settings=jsonb_set(candidate_settings,'{excluded_project_source_ids}',jsonb_build_array(CAST(? AS text))) WHERE analysis_id=?")
        .params(excluded.toString(), analysis)
        .update();
    var first = call(post(url + "/approve"), request);
    assertThat(first.status).as(first.data.toString()).isEqualTo(202);
    assertThat(call(post(url + "/approve"), request).data).isEqualTo(first.data);
    UUID change = UUID.fromString(first.data.get("job_id").stringValue());
    var envelope =
        json.readTree(
            db.sql(
                    "SELECT o.payload::text FROM job j JOIN outbox o USING(job_id) WHERE j.parent_job_id=? AND j.job_type='DATASET_APPLY' AND o.worker_queue='ingestion'")
                .param(change)
                .query(String.class)
                .single());
    assertThat(envelope.path("parent_job_id").stringValue()).isEqualTo(change.toString());
    assertThat(envelope.path("job_id").stringValue()).isNotEqualTo(change.toString());
    var payload = envelope.path("payload");
    var expected = Messages.example("dataset-begin-change").get("payload").deepCopy();
    var begin = (ObjectNode) expected;
    begin
        .put("change_job_id", change.toString())
        .put("change_type", "INITIAL")
        .putNull("expected_schema_version");
    begin.putArray("target_project_source_ids").add(source.toString());
    begin.putArray("add_project_source_ids");
    begin.putArray("delete_project_source_ids");
    assertThat(payload).isEqualTo(begin);
    assertThat(
            db.sql(
                    "SELECT source_mapping_revision FROM project WHERE project_id=? AND status='APPLYING' AND current_job_id=?")
                .params(project, change)
                .query(Long.class)
                .single())
        .isEqualTo(1L);
    assertThat(
            db.sql(
                    "SELECT count(*) FROM project_source s JOIN shared_source ss USING(source_id) JOIN field_connector f USING(project_source_id) WHERE s.project_source_id=? AND s.status='APPLYING'")
                .param(source)
                .query(Integer.class)
                .single())
        .isEqualTo(1);
    var sample =
        json.readTree(
                db.sql("SELECT approved_samples::text FROM approved_change WHERE change_job_id=?")
                    .param(change)
                    .query(String.class)
                    .single())
            .get(0);
    return Map.of(
        "approved",
        first.status == 202,
        "approvedSampleRevision",
        sample.get("sample_revision").intValue(),
        "outbox",
        outbox(analysis),
        "operation",
        payload.get("operation").stringValue());
  }

  private int revision(UUID analysis) {
    return db.sql("SELECT current_revision FROM analysis WHERE analysis_id=?")
        .param(analysis)
        .query(Integer.class)
        .single();
  }

  private JsonNode candidate(UUID a) {
    return json.readTree(
        db.sql("SELECT candidate_settings::text FROM analysis WHERE analysis_id=?")
            .param(a)
            .query(String.class)
            .single());
  }

  private List<String> outbox(UUID a) {
    return db.sql("SELECT message_type FROM outbox JOIN job USING(job_id) WHERE analysis_id=?")
        .param(a)
        .query(String.class)
        .list();
  }

  private JsonNode command(UUID j) {
    return json.readTree(
        db.sql("SELECT payload->'payload' FROM outbox WHERE job_id=?")
            .param(j)
            .query(String.class)
            .single());
  }

  private InitialAnalysisResults.Outcome complete(
      ObjectNode event, UUID job, String purpose, int rev, boolean success) {
    String old =
        event
            .path("payload")
            .path("source_results")
            .get(0)
            .get("sample_ref")
            .get("key")
            .stringValue()
            .split("/")[5];
    var e =
        (ObjectNode)
            json.readTree(
                event
                    .toString()
                    .replace(old, job.toString())
                    .replace("/revisions/1/", "/revisions/" + rev + "/"));
    e.put("job_id", job.toString());
    var p = (ObjectNode) e.get("payload");
    p.put("purpose", purpose).put("revision", rev);
    var row = (ObjectNode) p.get("source_results").get(0);
    if (!purpose.equals("RETRY_SOURCE") || !success) p.putNull("recommendation_sample_count");
    if (!success) {
      p.put("status", "FAILED").putNull("candidate");
      row.put("status", "FAILED")
          .put("validation_status", "FAILED")
          .putNull("sample_ref")
          .putNull("intermediate_ref");
      row.putObject("error")
          .put("code", "TECHNICAL_FAILURE")
          .put("message", "failed")
          .putObject("details");
    }
    doAnswer(
            call -> {
              JsonNode ref = call.getArgument(0);
              String key = call.getArgument(1);
              assertThat(ref.path("key").asString("")).isEqualTo(key);
              return key.endsWith("sample.json")
                  ? StorageExamples.samples().getFirst().put("revision", rev)
                  : StorageExamples.intermediate().put("job_id", job.toString());
            })
        .when(objects)
        .read(any(), anyString());
    var result = results.receive(e);
    if (result == InitialAnalysisResults.Outcome.ACCEPTED)
      assertThat(results.receive(e)).isEqualTo(InitialAnalysisResults.Outcome.DUPLICATE);
    return result;
  }
}
