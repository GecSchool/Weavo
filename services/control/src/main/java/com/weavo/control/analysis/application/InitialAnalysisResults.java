package com.weavo.control.analysis.application;

import static com.weavo.control.analysis.application.AnalysisSamples.require;

import com.weavo.control.analysis.application.AnalysisSamples.Scope;
import com.weavo.worker.infrastructure.messaging.AnalysisResultValidation;
import com.weavo.worker.infrastructure.messaging.MessageValidation;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
public class InitialAnalysisResults {
  private final JdbcClient db;
  private final TransactionTemplate tx;
  private final AnalysisSamples samples;
  private final ObjectMapper json;
  private final String bucket;

  public InitialAnalysisResults(
      JdbcClient db,
      TransactionTemplate tx,
      AnalysisSamples samples,
      ObjectMapper json,
      @org.springframework.beans.factory.annotation.Value(
              "${weavo.aws.bucket:${WEAVO_S3_BUCKET:weavo-local-artifacts}}")
          String bucket) {
    this.bucket = bucket;
    this.db = db;
    this.tx = tx;
    this.samples = samples;
    this.json = json;
  }

  public enum Outcome {
    ACCEPTED,
    DUPLICATE,
    STALE,
    UNHANDLED
  }

  private record Event(
      UUID event,
      UUID job,
      UUID project,
      UUID analysis,
      UUID attempt,
      int revision,
      JsonNode payload) {
    Scope scope(String source) {
      return new Scope(
          project.toString(),
          analysis.toString(),
          source,
          job.toString(),
          attempt.toString(),
          revision);
    }
  }

  public Outcome receive(JsonNode envelope) {
    if (!"analysis.completed".equals(envelope.path("event_type").asString(""))
        || !"INITIAL".equals(envelope.path("payload").path("purpose").asString("")))
      return Outcome.UNHANDLED;
    MessageValidation.eventType(envelope);
    var payload = envelope.get("payload").deepCopy();
    AnalysisResultValidation.analysisCompleted(payload, "$.payload");
    var e =
        new Event(
            id(envelope, "event_id"),
            id(envelope, "job_id"),
            id(payload, "project_id"),
            id(payload, "analysis_id"),
            id(payload, "attempt_id"),
            payload.get("revision").intValue(),
            payload);
    if (known(e)) return Outcome.DUPLICATE;
    var requested = current(e, false);
    if (requested == null) return Outcome.STALE;
    var sources = verify(e, requested);
    return tx.execute(transaction -> {
      if (current(e, true) == null) return known(e) ? Outcome.DUPLICATE : Outcome.STALE;
      // Check the DB clock again after lock waits and all S3 reads.
      int accepted =
          db.sql(
                  """
                  UPDATE job SET status=?,completed_at=clock_timestamp(),accepted_event_id=?,
                      accepted_result_ref=CAST(? AS jsonb)
                  WHERE job_id=? AND active_attempt_id=? AND lease_expires_at>clock_timestamp()
                    AND run_deadline>clock_timestamp() AND accepted_event_id IS NULL
                  """)
              .params(
                  payload.get("status").stringValue(),
                  e.event,
                  json.writeValueAsString(
                      Map.of(
                          "bucket",
                          bucket,
                          "key",
                          "analysis/"
                              + e.analysis
                              + "/jobs/"
                              + e.job
                              + "/attempts/"
                              + e.attempt
                              + "/result.json")),
                  e.job,
                  e.attempt)
              .update();
      if (accepted == 0) return Outcome.STALE;
      db.sql("INSERT INTO received_event(event_id,job_id,attempt_id) VALUES (?,?,?)")
          .params(e.event, e.job, e.attempt)
          .update();
      boolean ready = !payload.get("candidate").isNull();
      db.sql(
              """
              UPDATE analysis SET status=?,candidate_settings=CAST(? AS jsonb),recommendation_sample_count=?
              WHERE analysis_id=?
              """)
          .param(ready ? "READY" : "FAILED")
          .param(ready ? payload.get("candidate").toString() : null)
          .param(
              payload.path("recommendation_sample_count").isIntegralNumber()
                  ? payload.get("recommendation_sample_count").intValue()
                  : null)
          .param(e.analysis)
          .update();
      for (var s : sources) {
        var ref = s.get("sample_ref");
        db.sql(
                """
                INSERT INTO source_validation(analysis_id,candidate_revision,project_source_id,validation_status,
                  sample_ref,sample_revision,result_status,result_error,intermediate_ref,result_job_id,result_attempt_id)
                VALUES(?,?,?,?,CAST(? AS jsonb),?,?,CAST(? AS jsonb),CAST(? AS jsonb),?,?)
                """)
            .param(e.analysis)
            .param(e.revision)
            .param(id(s, "project_source_id"))
            .param(s.get("validation_status").stringValue())
            .param(nullableJson(ref))
            .param(ref.isNull() ? null : e.revision)
            .param(s.get("status").stringValue())
            .param(nullableJson(samples.error(s.get("error"))))
            .param(nullableJson(s.get("intermediate_ref")))
            .param(e.job)
            .param(e.attempt)
            .update();
      }
      db.sql("UPDATE project SET status=?,current_job_id=NULL WHERE project_id=?")
          .params(ready ? "AWAITING_APPROVAL" : "NEEDS_REVIEW", e.project)
          .update();
      return Outcome.ACCEPTED;
    });
  }

  private static UUID id(JsonNode node, String key) {
    return UUID.fromString(node.get(key).stringValue());
  }

  private static String nullableJson(JsonNode n) {
    return n == null || n.isNull() ? null : n.toString();
  }

  private boolean known(Event e) {
    return db.sql("SELECT EXISTS(SELECT 1 FROM received_event WHERE event_id=? AND job_id=?)")
        .params(e.event, e.job)
        .query(Boolean.class)
        .single();
  }

  private JsonNode current(Event e, boolean lock) {
    String sql =
        """
        SELECT o.payload->'payload'->'sources' FROM project p JOIN analysis a ON a.project_id=p.project_id
        JOIN job j ON j.analysis_id=a.analysis_id AND j.project_id=p.project_id JOIN outbox o ON o.job_id=j.job_id
        WHERE p.project_id=? AND a.analysis_id=? AND j.job_id=? AND p.current_job_id=j.job_id AND p.current_analysis_id=a.analysis_id
          AND p.status='ANALYZING' AND a.mode='INITIAL' AND a.status='RUNNING' AND a.current_revision=?
          AND j.status='RUNNING' AND j.active_attempt_id=? AND j.lease_expires_at>clock_timestamp()
          AND j.run_deadline>clock_timestamp() AND j.accepted_event_id IS NULL AND o.worker_queue='analysis'
        """;
    return db.sql(sql + (lock ? " FOR UPDATE OF p,a,j" : ""))
        .params(e.project, e.analysis, e.job, e.revision, e.attempt)
        .query(String.class)
        .optional()
        .map(json::readTree)
        .orElse(null);
  }

  private List<JsonNode> verify(Event e, JsonNode requested) {
    var urls = new HashMap<String, String>();
    for (var s : requested)
      urls.put(s.get("project_source_id").stringValue(), s.get("url").stringValue());
    var p = e.payload;
    var candidate = p.get("candidate");
    var fields = new HashSet<String>();
    var configs = new HashSet<String>();
    if (!candidate.isNull()) {
      var schema = candidate.path("schema").path("fields");
      require(schema.isArray() && !schema.isEmpty());
      int order = 0;
      for (var f : schema) {
        require(
            fields.add(f.get("field_id").stringValue())
                && f.path("recommendation_reason").isTextual());
        var field = (ObjectNode) f;
        if (!field.has("description")) field.putNull("description");
        if (!field.has("display_order")) field.put("display_order", order);
        order++;
      }
      for (var c : candidate.get("source_configs")) {
        String source = c.get("project_source_id").stringValue();
        require(urls.containsKey(source) && configs.add(source));
        var ids = new HashSet<String>();
        for (var f : c.get("field_connectors")) require(ids.add(f.get("field_id").stringValue()));
        require(ids.equals(fields));
      }
      for (var excluded : candidate.get("excluded_project_source_ids"))
        require(urls.containsKey(excluded.stringValue()));
    }
    var rows = new ArrayList<JsonNode>();
    p.get("source_results").forEach(rows::add);
    String status = p.get("status").stringValue();
    if (rows.isEmpty() && status.equals("FAILED") && p.get("error").isObject()) {
      for (var source : urls.keySet()) {
        var s =
            json.createObjectNode()
                .put("project_source_id", source)
                .put("status", "FAILED")
                .put("validation_status", "UNVERIFIABLE");
        s.putNull("sample_ref");
        s.putNull("intermediate_ref");
        s.set("error", p.get("error"));
        rows.add(s);
      }
    }
    var seen = new HashSet<String>();
    var keys = new HashMap<String, Set<String>>();
    var refs = new HashMap<String, JsonNode>();
    int successes = 0, failed = 0;
    for (var s : rows) {
      String source = s.get("project_source_id").stringValue();
      require(urls.containsKey(source) && seen.add(source));
      var scope = e.scope(source);
      var intermediate = s.get("intermediate_ref");
      if (!intermediate.isNull()) {
        var body = samples.intermediate(scope, intermediate, urls.get(source));
        var existing = new HashSet<String>();
        for (var f : body.get("fields"))
          require(existing.add(f.get("candidate_key").stringValue()));
        keys.put(source, existing);
        refs.put(source, intermediate);
      }
      boolean passed = s.get("validation_status").stringValue().equals("PASSED");
      boolean success = s.get("status").stringValue().equals("SUCCEEDED");
      require(success == passed);
      if (success) {
        require(configs.contains(source));
        successes++;
      }
      if (s.get("status").stringValue().equals("FAILED")) failed++;
      samples.read(scope, s.get("sample_ref"), fields, passed);
    }
    require(seen.equals(urls.keySet()) && (successes > 0) == !candidate.isNull());
    require(status.equals(successes == 0 ? "FAILED" : failed > 0 ? "PARTIAL" : "SUCCEEDED"));
    if (!candidate.isNull())
      for (var m : candidate.get("candidate_mappings")) {
        String source = m.get("project_source_id").stringValue();
        require(
            m.get("intermediate_ref").equals(refs.get(source))
                && keys.get(source).contains(m.get("candidate_key").stringValue())
                && fields.contains(m.get("field_id").stringValue()));
      }
    return rows;
  }
}
