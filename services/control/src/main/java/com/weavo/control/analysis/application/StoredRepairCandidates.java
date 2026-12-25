package com.weavo.control.analysis.application;

import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 저장된 복구 증거를 같은 분석 ID로 리비전 승인에 인계해 원래 샘플 경로를 보존한다. */
@Service
class StoredRepairCandidates {
  private final JdbcClient db;
  private final ObjectMapper json;
  private final RevisionCandidates revisions;
  private final CandidateEditing edits;

  StoredRepairCandidates(
      JdbcClient db, ObjectMapper json, RevisionCandidates revisions, CandidateEditing edits) {
    this.db = db;
    this.json = json;
    this.revisions = revisions;
    this.edits = edits;
  }

  private record Evidence(UUID job, String link, JsonNode request) {}

  private Evidence evidence(CandidateEditing.State state) {
    return db.sql(
            """
            SELECT j.job_id,d.project_source_id,o.payload->'payload'
            FROM source_repair d JOIN job j ON j.job_id=d.analysis_job_id
            JOIN source_issue i ON i.issue_id=d.issue_id
            JOIN project_source ps ON ps.project_source_id=d.project_source_id AND ps.project_id=j.project_id
            JOIN shared_source sh ON sh.source_id=ps.source_id AND sh.source_id=d.source_id
            JOIN outbox o ON o.job_id=j.job_id AND o.message_type='analysis.execute'
            WHERE j.analysis_id=? AND j.project_id=? AND j.status='SUCCEEDED'
              AND j.accepted_event_id IS NOT NULL AND d.status='APPROVAL_REQUIRED'
              AND i.project_source_id=ps.project_source_id AND i.resolved_at IS NULL
              AND i.evidence->>'collection_job_id'=d.collection_job_id::text
              AND i.evidence->>'source_job_id'=d.source_job_id::text
              AND sh.status='ACTIVE' AND ps.status='ACTIVE' AND sh.navigation_revision=d.navigation_revision
              AND ps.connector_revision=(o.payload->'payload'->'recovery_baselines'->0->>'connector_revision')::integer
            FOR SHARE OF i,ps,sh FOR UPDATE OF d
            """)
        .params(state.analysis(), state.project())
        .query((r, n) ->
            new Evidence(r.getObject(1, UUID.class), r.getString(2), json.readTree(r.getString(3))))
        .optional()
        .orElseThrow(() -> new CandidateEditing.Conflict(state.revision()));
  }

  void requireCurrent(CandidateEditing.State state) {
    if (db.sql(
            "SELECT EXISTS(SELECT 1 FROM source_repair d JOIN job j ON j.job_id=d.analysis_job_id WHERE j.analysis_id=?)")
        .param(state.analysis())
        .query(Boolean.class)
        .single()) evidence(state);
  }

  /** 다른 출처가 있으면 후보 revision을 올리고 그 출처들의 검증만 요청한다. */
  boolean prepare(CandidateEditing.State state, JsonNode published) {
    var proof = evidence(state);
    if (published == null || !state.status().equals("READY"))
      throw new CandidateEditing.Conflict(state.revision());
    record Previous(UUID analysis) {}
    var previous =
        db.sql(
                """
                SELECT p.current_analysis_id FROM project p LEFT JOIN analysis a ON a.analysis_id=p.current_analysis_id
                WHERE p.project_id=? AND p.status='ACTIVE' AND p.current_job_id IS NULL
                  AND (a.analysis_id IS NULL OR a.status NOT IN ('RUNNING','READY') OR EXISTS(SELECT 1 FROM approved_change c WHERE c.analysis_id=a.analysis_id AND c.end_confirmed_at IS NOT NULL))
                """)
            .param(state.project())
            .query((r, n) -> new Previous(r.getObject(1, UUID.class)))
            .optional()
            .orElseThrow(() -> new CandidateEditing.Conflict(state.revision()));
    var base = proof.request.path("recovery_baselines").get(0);
    int version = published.path("schema_version").asInt();
    var sources = revisions.active(state.project(), version);
    var original = sources.path(proof.link);
    if (version != base.path("schema_version").asInt()
        || !CandidatePatch.index(base.path("schema").path("fields"), "field_id")
            .equals(CandidatePatch.index(published.path("schema").path("fields"), "field_id"))
        || !CandidatePatch.index(base.path("field_connectors"), "field_id")
            .equals(CandidatePatch.index(original.path("field_connectors"), "field_id"))
        || !original
            .path("navigation")
            .equals(
                proof
                    .request
                    .path("current_candidate")
                    .path("source_configs")
                    .get(0)
                    .path("navigation"))) throw new CandidateEditing.Conflict(state.revision());
    var candidate = state.candidate().deepCopy();
    var configs = candidate.withArray("source_configs");
    var repaired = (ObjectNode) configs.get(0);
    var others = new TreeSet<>(sources.propertyNames());
    if (configs.size() != 1
        || !proof.link.equals(repaired.path("project_source_id").asString())
        || !others.remove(proof.link)) throw new CandidateApproval.ValidationIncomplete();
    repaired.put(
        "connector_revision", Math.incrementExact(original.get("connector_revision").intValue()));
    for (var id : others) {
      var entry = sources.get(id);
      var config =
          configs
              .addObject()
              .put("project_source_id", id)
              .put(
                  "connector_revision",
                  Math.incrementExact(entry.get("connector_revision").intValue()));
      config.set("navigation", entry.get("navigation"));
      config.set("field_connectors", entry.get("field_connectors"));
    }
    db.sql(
            "UPDATE analysis SET mode='SCHEMA_REVISION',candidate_settings=CAST(? AS jsonb) WHERE analysis_id=?")
        .params(candidate.toString(), state.analysis())
        .update();
    db.sql("UPDATE project SET current_analysis_id=? WHERE project_id=?")
        .params(state.analysis(), state.project())
        .update();
    UUID job = proof.job;
    if (!others.isEmpty()) {
      int revision = state.revision() + 1;
      edits.advance(state, candidate, Set.of());
      for (var id : others)
        db.sql(
                "INSERT INTO source_validation(analysis_id,candidate_revision,project_source_id,validation_status,result_status) VALUES(?,?,?,'PENDING','PENDING')")
            .params(state.analysis(), revision, UUID.fromString(id))
            .update();
      var locked = edits.lock(state.project(), state.analysis(), null);
      job = edits.enqueue(locked, revision, candidate, "REVALIDATE", others, edits.sources(locked));
    }
    db.sql(
            "INSERT INTO revision_candidate_baseline(analysis_id,previous_analysis_id,start_job_id,published_version,published_schema,active_sources) VALUES(?,?,?,?,CAST(? AS jsonb),CAST(? AS jsonb))")
        .param(state.analysis())
        .param(previous.analysis)
        .param(job)
        .param(version)
        .param(published.get("schema").toString())
        .param(sources.toString())
        .update();
    return !others.isEmpty();
  }

  void approved(UUID analysis) {
    db.sql(
            "UPDATE source_repair d SET status='APPROVED' FROM job j WHERE j.job_id=d.analysis_job_id AND j.analysis_id=? AND d.status='APPROVAL_REQUIRED'")
        .param(analysis)
        .update();
  }
}
