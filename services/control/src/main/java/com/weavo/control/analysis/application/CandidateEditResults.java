package com.weavo.control.analysis.application;

import static com.weavo.control.analysis.application.AnalysisSamples.require;
import static com.weavo.control.analysis.application.InitialAnalysisResults.Outcome.*;

import com.weavo.control.analysis.application.InitialAnalysisResults.Outcome;
import com.weavo.siteaccess.rule.Navigation;
import com.weavo.worker.infrastructure.messaging.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.*;
import tools.jackson.databind.node.*;

@Service
public class CandidateEditResults {
  private final JdbcClient db;
  private final CandidateEditing edits;
  private final AnalysisSamples samples;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  private final String bucket;

  public CandidateEditResults(
      JdbcClient db,
      CandidateEditing edits,
      AnalysisSamples samples,
      ObjectMapper json,
      TransactionTemplate tx,
      @Value("${weavo.aws.bucket:${WEAVO_S3_BUCKET:weavo-local-artifacts}}") String bucket) {
    this.db = db;
    this.edits = edits;
    this.samples = samples;
    this.json = json;
    this.tx = tx;
    this.bucket = bucket;
  }

  private static UUID id(JsonNode node, String name) {
    return UUID.fromString(node.get(name).stringValue());
  }

  // Data can omit optional metadata that Analysis serializes as explicit nulls.
  private static JsonNode comparableSchema(JsonNode schema) {
    var copy = schema.deepCopy();
    for (var node : copy.path("fields")) {
      var field = (ObjectNode) node;
      if (field.path("description").isNull()) field.remove("description");
      if (field.path("recommendation_reason").isNull()) field.remove("recommendation_reason");
    }
    return copy;
  }

  public Outcome receive(JsonNode event) {
    var p = event.path("payload");
    String purpose = p.path("purpose").asString("");
    boolean add = purpose.equals("ADD_SOURCE");
    if (!event.path("event_type").asString("").equals("analysis.completed")
        || !Set.of("RETRY_SOURCE", "REVALIDATE", "ADD_SOURCE").contains(purpose)) return UNHANDLED;
    MessageValidation.eventType(event);
    AnalysisResultValidation.analysisCompleted(p, "payload");
    var job = id(event, "job_id");
    var attempt = id(p, "attempt_id");
    var project = id(p, "project_id");
    var analysis = id(p, "analysis_id");
    var eid = id(event, "event_id");
    int rev = p.get("revision").intValue();
    var cmd =
        db.sql(
                """
                SELECT o.payload->'payload' FROM outbox o JOIN job j USING(job_id)
                JOIN analysis a ON a.analysis_id=j.analysis_id JOIN project pr ON pr.project_id=j.project_id
                WHERE j.job_id=? AND j.analysis_id=? AND j.project_id=? AND j.active_attempt_id=? AND j.status='RUNNING'
                  AND j.lease_expires_at>clock_timestamp() AND j.run_deadline>clock_timestamp() AND a.current_revision=? AND pr.current_analysis_id=a.analysis_id
                  AND a.status IN ('READY','FAILED') AND o.payload->'payload'->>'purpose'=? AND o.payload->'payload'->>'revision'=?
                """)
            .params(job, analysis, project, attempt, rev, purpose, "" + rev)
            .query(String.class)
            .optional()
            .map(json::readTree);
    if (cmd.isEmpty()) return known(job, eid) ? DUPLICATE : STALE;
    var targets = CandidatePatch.index(cmd.get().get("sources"), "project_source_id");
    var rows = CandidatePatch.index(p.get("source_results"), "project_source_id");
    if (rows.isEmpty()
        && "FAILED".equals(p.get("status").stringValue())
        && p.get("error").isObject())
      for (String source : targets.keySet()) {
        var row =
            json.createObjectNode()
                .put("project_source_id", source)
                .put("status", "FAILED")
                .put("validation_status", "UNVERIFIABLE")
                .putNull("sample_ref")
                .putNull("intermediate_ref");
        row.set("error", p.get("error"));
        rows.put(source, row);
      }
    require(rows.keySet().equals(targets.keySet()));
    boolean retry = purpose.equals("RETRY_SOURCE");
    var candidate = cmd.get().get("current_candidate").deepCopy();
    var passed =
        rows.values().stream()
            .filter(r -> "PASSED".equals(r.path("validation_status").asString("")))
            .count();
    String overall = passed == 0 ? "FAILED" : passed == rows.size() ? "SUCCEEDED" : "PARTIAL";
    require(overall.equals(p.get("status").stringValue()) && (!retry || targets.size() == 1));
    if ((retry || add) && passed > 0) {
      var proposal = p.get("candidate");
      require(proposal.isObject());
      if (add) {
        require(
            comparableSchema(candidate.path("schema"))
                .equals(comparableSchema(proposal.path("schema"))));
        var target = targets.keySet().iterator().next();
        var config =
            CandidatePatch.index(proposal.path("source_configs"), "project_source_id").get(target);
        require(
            config != null
                && config.path("connector_revision").asInt() == 1
                && Navigation.normalizedListUrl(config.at("/navigation/list_url").stringValue())
                    .equals(
                        Navigation.normalizedListUrl(
                            targets.get(target).path("url").stringValue())));
        require(
            CandidatePatch.index(config.path("field_connectors"), "field_id")
                .keySet()
                .equals(CandidatePatch.index(candidate.at("/schema/fields"), "field_id").keySet()));
        ((ObjectNode) candidate).withArray("source_configs").add(config);
      } else if (candidate.path("schema").isNull()) {
        candidate = proposal.deepCopy();
        require(
            CandidatePatch.index(candidate.get("source_configs"), "project_source_id")
                    .keySet()
                    .equals(targets.keySet())
                && candidate.get("excluded_project_source_ids").isEmpty());
        for (var m : candidate.get("candidate_mappings"))
          require(targets.containsKey(m.path("project_source_id").asString("")));
        int i = 0;
        for (var f : candidate.path("schema").path("fields"))
          ((ObjectNode) f).put("display_order", i++);
      } else {
        var target = targets.keySet().iterator().next();
        for (String key : List.of("source_configs", "candidate_mappings")) {
          var list = ((ObjectNode) candidate).putArray(key);
          for (var old : cmd.get().get("current_candidate").get(key))
            if (!old.path("project_source_id").asString("").equals(target)) list.add(old);
          for (var item : proposal.get(key))
            if (item.path("project_source_id").asString("").equals(target)) list.add(item);
        }
      }
    }
    var fieldIds =
        candidate.path("schema").isNull()
            ? Set.<String>of()
            : CandidatePatch.index(candidate.path("schema").path("fields"), "field_id").keySet();
    for (var entry : rows.entrySet()) {
      var source = entry.getKey();
      var r = entry.getValue();
      var scope =
          new AnalysisSamples.Scope(
              project.toString(),
              analysis.toString(),
              source,
              job.toString(),
              attempt.toString(),
              rev);
      boolean success = "PASSED".equals(r.get("validation_status").stringValue());
      require(success == "SUCCEEDED".equals(r.get("status").stringValue()));
      if (retry && success) {
        var ref = r.get("intermediate_ref");
        var body = samples.intermediate(scope, ref, targets.get(source).get("url").stringValue());
        var config =
            CandidatePatch.index(candidate.path("source_configs"), "project_source_id").get(source);
        require(
            config != null
                && CandidatePatch.index(config.get("field_connectors"), "field_id")
                    .keySet()
                    .equals(fieldIds));
        var keys = new HashSet<String>();
        for (var f : body.get("fields")) keys.add(f.path("candidate_key").asString(""));
        for (var m : candidate.path("candidate_mappings"))
          if (source.equals(m.path("project_source_id").asString("")))
            require(
                ref.equals(m.get("intermediate_ref"))
                    && fieldIds.contains(m.path("field_id").asString(""))
                    && keys.contains(m.path("candidate_key").asString("")));
      }
      if (!retry && !add && success) {
        var sent =
            CandidatePatch.index(candidate.get("source_configs"), "project_source_id").get(source);
        var validated =
            CandidatePatch.index(p.path("candidate").path("source_configs"), "project_source_id")
                .get(source);
        require(sent != null && validated != null);
        // Analysis can downgrade HTTP to browser access after exercising the navigation.
        var navigation = (ObjectNode) sent.get("navigation");
        var verified = validated.get("navigation");
        var adjusted = navigation.deepCopy();
        adjusted.set("list_access", verified.get("list_access"));
        require(
            json.treeToValue(adjusted, Navigation.class)
                .equals(json.treeToValue(verified, Navigation.class)));
        sent.set("navigation", adjusted);
      }
      samples.read(scope, r.get("sample_ref"), fieldIds, success);
    }
    var merged = (ObjectNode) candidate;
    return tx.execute(t -> {
      CandidateEditing.State st;
      try {
        st = edits.lock(project, analysis, null);
      } catch (CandidateEditing.Unavailable deleted) {
        return STALE;
      }
      if (known(job, eid)) return DUPLICATE;
      if (!st.current() || st.revision() != rev || !Set.of("READY", "FAILED").contains(st.status()))
        return STALE;
      var resultRef =
          json.createObjectNode()
              .put("bucket", bucket)
              .put(
                  "key",
                  "analysis/"
                      + analysis
                      + "/jobs/"
                      + job
                      + "/attempts/"
                      + attempt
                      + "/result.json");
      int changed =
          db.sql(
                  """
                  UPDATE job SET accepted_event_id=?,accepted_result_ref=CAST(? AS jsonb),status=?,completed_at=clock_timestamp()
                  WHERE job_id=? AND active_attempt_id=? AND status='RUNNING' AND lease_expires_at>clock_timestamp() AND run_deadline>clock_timestamp()
                  """)
              .params(eid, resultRef.toString(), overall, job, attempt)
              .update();
      if (changed == 0) return STALE;
      db.sql("INSERT INTO received_event(event_id,job_id,attempt_id) VALUES(?,?,?)")
          .params(eid, job, attempt)
          .update();
      if (!retry && passed > 0)
        db.sql("UPDATE analysis SET candidate_settings=CAST(? AS jsonb) WHERE analysis_id=?")
            .params(merged.toString(), analysis)
            .update();
      int applied = rev;
      if (retry && passed > 0) {
        var current = edits.sources(st);
        var pending = new HashSet<String>();
        current.forEach((k, v) -> {
          if (v.validation().equals("PENDING")) pending.add(k);
        });
        if (st.candidate() != null) {
          // Other jobs may have finalized navigation for an unaffected source at the same revision.
          var retained =
              CandidatePatch.index(st.candidate().get("source_configs"), "project_source_id");
          var configs = (ArrayNode) merged.get("source_configs");
          for (int i = 0; i < configs.size(); i++) {
            String id = configs.get(i).get("project_source_id").stringValue();
            if (!targets.containsKey(id)) configs.set(i, retained.get(id));
          }
        }
        edits.advance(st, merged, pending);
        applied++;
        if (!pending.isEmpty()) edits.enqueue(st, applied, merged, "REVALIDATE", pending, current);
        db.sql("UPDATE project SET status='AWAITING_APPROVAL' WHERE project_id=?")
            .param(project)
            .update();
        db.sql("UPDATE analysis SET recommendation_sample_count=? WHERE analysis_id=?")
            .param(
                p.path("recommendation_sample_count").isIntegralNumber()
                    ? p.get("recommendation_sample_count").intValue()
                    : null)
            .param(analysis)
            .update();
      }
      for (var row : rows.values()) {
        var ref = row.get("sample_ref");
        var interim = row.get("intermediate_ref");
        require(
            db.sql(
                        """
                        UPDATE source_validation SET validation_status=?,result_status=?,result_error=CAST(? AS jsonb),
                          sample_ref=CAST(? AS jsonb),sample_revision=?,result_job_id=?,result_attempt_id=?,inheritance_reason=?,
                          intermediate_ref=coalesce(CAST(? AS jsonb),intermediate_ref)
                        WHERE analysis_id=? AND candidate_revision=? AND project_source_id=?
                        """)
                    .param(row.get("validation_status").stringValue())
                    .param(row.get("status").stringValue())
                    .param(
                        row.get("error").isNull()
                            ? null
                            : samples.error(row.get("error")).toString())
                    .param(ref.isNull() ? null : ref.toString())
                    .param(ref.isNull() ? null : rev)
                    .param(job)
                    .param(attempt)
                    .param(applied == rev ? null : "RETRY_RESULT")
                    .param(retry && !interim.isNull() ? interim.toString() : null)
                    .param(analysis)
                    .param(applied)
                    .param(id(row, "project_source_id"))
                    .update()
                == 1);
      }
      return ACCEPTED;
    });
  }

  private boolean known(UUID job, UUID event) {
    return db.sql("SELECT EXISTS(SELECT 1 FROM received_event WHERE job_id=? AND event_id=?)")
        .params(job, event)
        .query(Boolean.class)
        .single();
  }
}
