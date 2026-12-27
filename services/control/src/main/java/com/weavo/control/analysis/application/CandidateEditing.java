package com.weavo.control.analysis.application;

import com.weavo.control.job.application.JobLedger;
import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import java.sql.Timestamp;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.*;
import tools.jackson.databind.node.*;

@Service
public class CandidateEditing {
  public static class Unavailable extends RuntimeException {}

  public static class Conflict extends RuntimeException {
    public final int revision;

    public Conflict(int revision) {
      this.revision = revision;
    }
  }

  public record Edited(UUID analysisId, int candidateRevision, String validationStatus) {}

  record State(
      UUID project,
      UUID analysis,
      String purpose,
      int revision,
      ObjectNode candidate,
      String status,
      boolean current,
      String mode) {}

  record Source(String url, String validation, JsonNode intermediate, String shared) {}

  private final JdbcClient db;
  private final ObjectMapper json;
  private final JobLedger ledger;
  private final int window;

  public CandidateEditing(
      JdbcClient db,
      ObjectMapper json,
      JobLedger ledger,
      @Value("${weavo.analysis.start-window-seconds:600}") int window) {
    this.db = db;
    this.json = json;
    this.ledger = ledger;
    this.window = window;
  }

  State lock(UUID project, UUID analysis, UUID owner) {
    return db.sql(
            """
            SELECT p.collection_purpose,a.current_revision,a.candidate_settings::text,a.status,
              (p.current_analysis_id=a.analysis_id AND
                ((a.mode='INITIAL' AND p.status IN ('AWAITING_APPROVAL','ANALYZING','NEEDS_REVIEW'))
                 OR (a.mode='SCHEMA_REVISION' AND p.status='ACTIVE')
                 OR (a.mode='SOURCE_ATTACHMENT' AND p.status IN ('ACTIVE','NEEDS_REVIEW'))))
              OR (a.mode='SOURCE_ATTACHMENT' AND p.status IN ('APPLYING','NEEDS_REVIEW')
                  AND EXISTS (SELECT 1 FROM revision_candidate_baseline b
                    WHERE b.analysis_id=a.analysis_id AND NOT b.public_schema AND b.previous_analysis_id=p.current_analysis_id)), a.mode
            FROM project p JOIN analysis a USING(project_id)
            WHERE p.project_id=:project AND a.analysis_id=:analysis AND (a.mode IN ('INITIAL','SCHEMA_REVISION','SOURCE_ATTACHMENT') OR (a.mode='REPAIR_CONNECTOR' AND EXISTS(SELECT 1 FROM job j JOIN source_repair d ON d.analysis_job_id=j.job_id WHERE j.analysis_id=a.analysis_id AND d.status='APPROVAL_REQUIRED')))
              AND p.status NOT IN ('DELETING','DELETE_FAILED')
            AND (CAST(:owner AS uuid) IS NULL OR p.owner_id=:owner) FOR UPDATE OF p,a
            """)
        .param("project", project)
        .param("analysis", analysis)
        .param("owner", owner)
        .query((r, n) ->
            new State(
                project,
                analysis,
                r.getString(1),
                r.getInt(2),
                r.getString(3) == null ? null : (ObjectNode) json.readTree(r.getString(3)),
                r.getString(4),
                r.getBoolean(5),
                r.getString(6)))
        .optional()
        .orElseThrow(Unavailable::new);
  }

  Map<String, Source> sources(State state) {
    var rows = new LinkedHashMap<String, Source>();
    db.sql(
            """
            SELECT s.project_source_id,s.submitted_list_url,v.validation_status,v.intermediate_ref::text,s.source_id
            FROM source_validation v JOIN project_source s USING(project_source_id)
            WHERE v.analysis_id=? AND v.candidate_revision=? AND s.project_id=? ORDER BY s.project_source_id
            """)
        .params(state.analysis, state.revision, state.project)
        .query((r, n) -> {
          rows.put(
              r.getString(1),
              new Source(
                  r.getString(2),
                  r.getString(3),
                  r.getString(4) == null ? null : json.readTree(r.getString(4)),
                  r.getString(5)));
          return true;
        })
        .list();
    return rows;
  }

  static void active(State st) {
    if (!st.current || !Set.of("RUNNING", "READY", "FAILED").contains(st.status))
      throw new Conflict(st.revision);
  }

  static void revision(State st, int expected) {
    active(st);
    if (st.revision != expected) throw new Conflict(st.revision);
  }

  @Transactional
  public UUID retry(UUID owner, UUID project, UUID analysis, UUID source) {
    var st = lock(project, analysis, owner);
    active(st);
    var rows = sources(st);
    String purpose =
        switch (st.mode) {
          case "INITIAL" -> "RETRY_SOURCE";
          case "SOURCE_ATTACHMENT" -> "ADD_SOURCE";
          default -> throw new Conflict(st.revision);
        };
    var row = rows.get(source.toString());
    if (row == null) throw new Unavailable();
    if (!Set.of("UNVERIFIABLE", "FAILED").contains(row.validation)
        || st.candidate != null
            && CandidatePatch.ids(st.candidate.get("excluded_project_source_ids"), "excluded")
                .contains(source.toString())) throw new Conflict(st.revision);
    var existing =
        db.sql(
                """
                SELECT j.job_id FROM job j JOIN outbox o USING(job_id) WHERE j.analysis_id=? AND j.status IN ('RUNNING','QUEUED')
                  AND o.payload->'payload'->>'purpose'=? AND o.payload->'payload'->>'revision'=? AND o.payload->'payload'->'sources'->0->>'project_source_id'=?
                """)
            .params(analysis, purpose, "" + st.revision, source.toString())
            .query(UUID.class)
            .optional();
    return existing.orElseGet(
        () -> enqueue(st, st.revision, st.candidate, purpose, Set.of(source.toString()), rows));
  }

  public record Removed(UUID analysisId, int candidateRevision) {}

  @Transactional
  public Removed markRemoval(UUID owner, UUID project, UUID analysis, int expected, UUID link) {
    var state = lock(project, analysis, owner);
    revision(state, expected);
    if (!state.mode.equals("SOURCE_ATTACHMENT")
        || !state.status.equals("READY")
        || sources(state).values().stream().anyMatch(row -> row.validation.equals("PENDING")))
      throw new Conflict(state.revision);
    if (!db.sql(
            "SELECT EXISTS(SELECT 1 FROM project_source WHERE project_id=? AND project_source_id=? AND status IN ('ACTIVE','NEEDS_REVIEW','APPLYING'))")
        .params(project, link)
        .query(Boolean.class)
        .single()) throw new Unavailable();
    if (db.sql(
                "INSERT INTO source_removal_candidate(analysis_id,project_source_id) VALUES(?,?) ON CONFLICT DO NOTHING")
            .params(analysis, link)
            .update()
        == 0) return new Removed(analysis, expected);
    advance(state, state.candidate, Set.of());
    return new Removed(analysis, expected + 1);
  }

  public record Added(UUID projectSourceId, UUID analysisId, int candidateRevision, UUID jobId) {}

  @Transactional
  public Added add(UUID owner, UUID project, UUID analysis, int expected, String url) {
    var state = lock(project, analysis, owner);
    revision(state, expected);
    if (!state.mode.equals("SOURCE_ATTACHMENT")
        || state.candidate == null
        || !state.status.equals("READY")) throw new Conflict(state.revision);
    if (sources(state).values().stream().anyMatch(row -> row.validation.equals("PENDING")))
      throw new Conflict(state.revision);
    var id = UUID.randomUUID();
    db.sql(
            "INSERT INTO project_source(project_source_id,project_id,submitted_list_url,status) VALUES(?,?,?,'PENDING')")
        .params(id, project, url)
        .update();
    advance(state, state.candidate, Set.of());
    int next = expected + 1;
    db.sql(
            "INSERT INTO source_validation(analysis_id,candidate_revision,project_source_id,validation_status,result_status) VALUES(?,?,?,'PENDING','PENDING')")
        .params(analysis, next, id)
        .update();
    var job =
        enqueue(
            state,
            next,
            state.candidate,
            "ADD_SOURCE",
            Set.of(id.toString()),
            sources(lock(project, analysis, owner)));
    return new Added(id, analysis, next, job);
  }

  @Transactional
  public Edited patch(UUID owner, UUID project, UUID analysis, JsonNode body) {
    var st = lock(project, analysis, owner);
    revision(st, expected(body));
    if (st.candidate == null) throw new Conflict(st.revision);
    var rows = sources(st);
    var urls = new HashMap<String, String>();
    rows.forEach((id, r) -> urls.put(id, r.url));
    if (st.mode.equals("SCHEMA_REVISION")
        && body.has("excluded_project_source_ids")
        && !body.path("excluded_project_source_ids").isEmpty())
      throw new IllegalArgumentException("excluded_project_source_ids");
    if (st.mode.equals("SOURCE_ATTACHMENT")) {
      for (var config : st.candidate.path("source_configs")) {
        var id = config.path("project_source_id").stringValue();
        urls.putIfAbsent(id, config.at("/navigation/list_url").stringValue());
      }
    }
    var change = CandidatePatch.apply(json, st.candidate, body, urls);
    if (st.mode.equals("SCHEMA_REVISION") && body.has("source_rules")) {
      var original = CandidatePatch.index(st.candidate.get("source_configs"), "project_source_id");
      for (var config : change.candidate().get("source_configs"))
        if (!original
            .get(config.path("project_source_id").stringValue())
            .get("navigation")
            .equals(config.get("navigation")))
          throw new IllegalArgumentException("source_rules.navigation");
    }
    var affected = change.affected();
    if (st.mode.equals("SOURCE_ATTACHMENT") && !rows.keySet().containsAll(affected))
      throw new IllegalArgumentException("source_rules");
    var excluded =
        CandidatePatch.ids(change.candidate().get("excluded_project_source_ids"), "excluded");
    rows.forEach((id, r) -> {
      if (!excluded.contains(id) && r.validation.equals("PENDING")) affected.add(id);
    });
    // Only successful validations can be inherited as a successful edit response.
    if (affected.isEmpty())
      rows.forEach((id, row) -> {
        if (!excluded.contains(id) && !row.validation.equals("PASSED")) affected.add(id);
      });
    advance(st, change.candidate(), affected);
    if (!affected.isEmpty())
      enqueue(st, st.revision + 1, change.candidate(), "REVALIDATE", affected, rows);
    return new Edited(analysis, st.revision + 1, affected.isEmpty() ? "PASSED" : "PENDING");
  }

  static int expected(JsonNode body) {
    var rev = body.path("expected_revision");
    CandidatePatch.check(
        rev.isIntegralNumber() && rev.canConvertToInt() && rev.intValue() > 0, "expected_revision");
    return rev.intValue();
  }

  void advance(State st, ObjectNode candidate, Set<String> affected) {
    db.sql(
            "UPDATE analysis SET current_revision=current_revision+1,candidate_settings=CAST(? AS jsonb),status='READY' WHERE analysis_id=?")
        .params(candidate.toString(), st.analysis)
        .update();
    db.sql(
            """
            INSERT INTO source_validation(analysis_id,candidate_revision,project_source_id,validation_status,sample_ref,sample_revision,inheritance_reason,
              result_status,result_error,intermediate_ref,result_job_id,result_attempt_id)
            SELECT analysis_id,candidate_revision+1,project_source_id,validation_status,sample_ref,sample_revision,'UNCHANGED_RULES',
              result_status,result_error,intermediate_ref,result_job_id,result_attempt_id FROM source_validation WHERE analysis_id=? AND candidate_revision=?
            """)
        .params(st.analysis, st.revision)
        .update();
    for (String id : affected)
      db.sql(
              """
              UPDATE source_validation SET validation_status='PENDING',sample_ref=NULL,sample_revision=NULL,inheritance_reason=NULL,result_status='PENDING',result_error=NULL
              WHERE analysis_id=? AND candidate_revision=? AND project_source_id=?
              """)
          .params(st.analysis, st.revision + 1, UUID.fromString(id))
          .update();
    db.sql(
            "UPDATE job SET status='CANCELLED',completed_at=clock_timestamp() WHERE analysis_id=? AND status IN ('QUEUED','RUNNING')")
        .param(st.analysis)
        .update();
  }

  UUID enqueue(
      State st,
      int rev,
      ObjectNode candidate,
      String purpose,
      Set<String> target,
      Map<String, Source> rows) {
    var payload =
        json.createObjectNode()
            .put("analysis_id", st.analysis.toString())
            .put("project_id", st.project.toString())
            .put("revision", rev)
            .put("purpose", purpose)
            .put("collection_purpose", st.purpose)
            .put("max_duration_seconds", 300);
    if (candidate == null) {
      candidate = json.createObjectNode();
      candidate.putNull("schema");
      candidate.putArray("source_configs");
      candidate.putArray("candidate_mappings");
      candidate.putArray("excluded_project_source_ids");
    }
    payload.set("current_candidate", candidate);
    var sources = payload.putArray("sources");
    var refs = payload.putArray("intermediate_refs");
    rows.forEach((id, r) -> {
      if (target.contains(id))
        sources
            .addObject()
            .put("project_source_id", id)
            .put("source_id", r.shared)
            .put("url", r.url);
      if (purpose.equals("RETRY_SOURCE") && r.intermediate != null && r.validation.equals("PASSED"))
        refs.addObject().put("project_source_id", id).set("intermediate_ref", r.intermediate);
    });
    payload.putNull("failure_context");
    payload.putArray("recovery_baselines");
    var now = db.sql("SELECT clock_timestamp()").query(Timestamp.class).single().toInstant();
    var job = UUID.randomUUID();
    ledger.enqueue(
        st.project,
        null,
        st.analysis,
        new CommandEnvelope<>(
            1,
            "analysis.execute",
            job.toString(),
            null,
            now.toString(),
            now.plusSeconds(window).toString(),
            payload));
    if (purpose.equals("REVALIDATE"))
      for (String id : target)
        db.sql(
                "UPDATE source_validation SET result_job_id=?,result_attempt_id=NULL WHERE analysis_id=? AND candidate_revision=? AND project_source_id=?")
            .params(job, st.analysis, rev, UUID.fromString(id))
            .update();
    return job;
  }

  @Transactional
  public void cancel(UUID owner, UUID project, UUID analysis, int expected) {
    var st = lock(project, analysis, owner);
    revision(st, expected);
    db.sql("UPDATE analysis SET status='CANCELLED' WHERE analysis_id=?").param(analysis).update();
    db.sql(
            "UPDATE job SET status='CANCELLED',completed_at=clock_timestamp() WHERE analysis_id=? AND status IN ('RUNNING','QUEUED')")
        .param(analysis)
        .update();
    if (st.mode.equals("SCHEMA_REVISION") || st.mode.equals("SOURCE_ATTACHMENT")) {
      if (st.mode.equals("SOURCE_ATTACHMENT"))
        db.sql(
                "UPDATE project_source SET status='CANCELLED' WHERE project_id=? AND status='PENDING' AND project_source_id IN (SELECT project_source_id FROM source_validation WHERE analysis_id=?)")
            .params(project, analysis)
            .update();
      db.sql(
              "UPDATE source_repair d SET status='NEEDS_REVIEW' FROM job j WHERE d.analysis_job_id=j.job_id AND j.analysis_id=? AND d.status='APPROVAL_REQUIRED'")
          .param(analysis)
          .update();
      db.sql(
              "UPDATE project SET current_analysis_id=(SELECT previous_analysis_id FROM revision_candidate_baseline WHERE analysis_id=?) WHERE project_id=?")
          .params(analysis, project)
          .update();
      return;
    }
    db.sql(
            "UPDATE project SET status='DRAFT',current_job_id=NULL,current_analysis_id=NULL WHERE project_id=?")
        .param(project)
        .update();
  }
}
