package com.weavo.control.analysis.application;

import com.weavo.worker.infrastructure.messaging.CommandEnvelope;
import java.sql.Timestamp;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Service
public class CandidateApproval {
  public static class PreviousChangePending extends RuntimeException {}

  public static class ValidationIncomplete extends RuntimeException {}

  public static class RemovalPreviewUnavailable extends RuntimeException {}

  private final SourceRemovalPreview removals;
  private final com.weavo.control.collection.application.DatasetCommands datasetCommands;
  private final JdbcClient db;
  private final CandidateEditing candidates;
  private final ObjectMapper json;
  private final ApprovedSourceMappings mappings;
  private final int window;
  private final RevisionCandidates revisions;
  private final StoredRepairCandidates repairs;
  private final TransactionTemplate transactions;

  public CandidateApproval(
      JdbcClient db,
      CandidateEditing candidates,
      ObjectMapper json,
      ApprovedSourceMappings mappings,
      RevisionCandidates revisions,
      StoredRepairCandidates repairs,
      TransactionTemplate transactions,
      SourceRemovalPreview removals,
      com.weavo.control.collection.application.DatasetCommands datasetCommands,
      @Value("${weavo.approval.start-window-seconds:600}") int window) {
    if (window < 1) throw new IllegalArgumentException("Approval start window must be positive");
    this.revisions = revisions;
    this.removals = removals;
    this.datasetCommands = datasetCommands;
    this.repairs = repairs;
    this.transactions = transactions;
    this.mappings = mappings;
    this.db = db;
    this.candidates = candidates;
    this.json = json;
    this.window = window;
  }

  public UUID approve(UUID owner, UUID project, UUID analysis, int revision) {
    var published = revisions.beforeApproval(owner, project, analysis);
    var deleted = published == null ? List.<UUID>of() : removals.targets(analysis);
    if (!removals.available(project, deleted)) throw new RemovalPreviewUnavailable();
    var change =
        transactions.execute(
            t -> approveLocked(owner, project, analysis, revision, published, deleted));
    if (change == null) throw new CandidateEditing.Conflict(revision + 1);
    return change;
  }

  private UUID approveLocked(
      UUID owner,
      UUID project,
      UUID analysis,
      int revision,
      tools.jackson.databind.JsonNode published,
      List<UUID> deleted) {
    var state = candidates.lock(project, analysis, owner);
    if (state.revision() != revision) throw new CandidateEditing.Conflict(state.revision());
    var existing =
        db.sql(
                "SELECT change_job_id FROM approved_change WHERE analysis_id=? AND candidate_revision=?")
            .params(analysis, revision)
            .query(UUID.class)
            .optional();
    if (existing.isPresent()) return existing.get();
    var metadata =
        db.sql(
                """
                SELECT j.job_id FROM job j JOIN outbox o USING(job_id) WHERE j.analysis_id=?
                  AND o.message_type='dataset.apply' AND o.payload->'payload'->>'operation'='UPDATE_SCHEMA_METADATA'
                """)
            .param(analysis)
            .query(UUID.class)
            .optional();
    if (metadata.isPresent()) return metadata.get();
    if (db.sql(
            "SELECT EXISTS(SELECT 1 FROM approved_change WHERE project_id=? AND end_confirmed_at IS NULL)")
        .param(project)
        .query(Boolean.class)
        .single()) throw new PreviousChangePending();
    if (state.mode().equals("REPAIR_CONNECTOR")) {
      if (repairs.prepare(state, published)) return null;
      state = candidates.lock(project, analysis, owner);
    }
    repairs.requireCurrent(state);
    CandidateEditing.active(state);
    if (!"READY".equals(state.status()) || state.candidate() == null)
      throw new ValidationIncomplete();

    var candidate = state.candidate();
    var configs = CandidatePatch.index(candidate.get("source_configs"), "project_source_id");
    var excluded = CandidatePatch.ids(candidate.get("excluded_project_source_ids"), "excluded");
    var targets = new TreeSet<>(configs.keySet());
    targets.removeAll(excluded);
    boolean attachment = state.mode().equals("SOURCE_ATTACHMENT");
    if (attachment) targets.retainAll(candidates.sources(state).keySet());
    if (!deleted.equals(removals.targets(analysis)))
      throw new CandidateEditing.Conflict(state.revision());
    if (targets.isEmpty() && deleted.isEmpty()) throw new ValidationIncomplete();
    // A failed source can lack a config. Only an explicit exclusion may remove it from approval.
    var analyzed =
        db.sql("SELECT DISTINCT project_source_id FROM source_validation WHERE analysis_id=?")
            .param(analysis)
            .query(String.class)
            .list();
    var covered = new HashSet<>(targets);
    covered.addAll(excluded);
    if (!covered.equals(Set.copyOf(analyzed))) throw new ValidationIncomplete();

    var samples =
        targets.isEmpty()
            ? json.createArrayNode()
            : db.sql(
                    """
                    SELECT jsonb_agg(jsonb_build_object('project_source_id',v.project_source_id,'sample_ref',v.sample_ref,
                        'sample_revision',v.sample_revision,'job_id',v.result_job_id,'attempt_id',v.result_attempt_id)
                        ORDER BY v.project_source_id)::text
                    FROM source_validation v JOIN project_source s USING(project_source_id)
                    WHERE v.analysis_id=:analysis AND v.candidate_revision=:revision AND s.project_id=:project
                      AND v.project_source_id IN (:targets) AND v.validation_status='PASSED' AND v.result_status='SUCCEEDED'
                      AND v.sample_ref IS NOT NULL AND v.result_job_id IS NOT NULL AND v.result_attempt_id IS NOT NULL
                      AND (v.sample_revision=:revision OR (v.sample_revision BETWEEN 1 AND :revision AND v.inheritance_reason IS NOT NULL))
                    """)
                .param("analysis", analysis)
                .param("revision", revision)
                .param("project", project)
                .param("targets", targets.stream().map(UUID::fromString).toList())
                .query(String.class)
                .optional()
                .map(json::readTree)
                .orElse(null);
    if (samples == null || samples.size() != targets.size()) throw new ValidationIncomplete();

    boolean isRevision = state.mode().equals("SCHEMA_REVISION");
    var version = isRevision || attachment ? revisions.checkApproval(state, published) : null;
    int previous = version == null ? 0 : version.version();
    if (version != null && version.metadataOnly())
      return publishMetadata(state, published, previous);
    int target = attachment ? previous : Math.incrementExact(previous);
    boolean publishedAttachment = attachment && version.publicSchema();
    boolean changeSources = attachment && (publishedAttachment || !deleted.isEmpty());
    boolean deleteBeforeFirstCollection = changeSources && !version.publicSchema();
    var firstTargets = deleteBeforeFirstCollection ? Set.<String>of() : targets;
    var parent = UUID.randomUUID();
    var child = UUID.randomUUID();
    db.sql(
            "INSERT INTO job(job_id,project_id,analysis_id,job_type,status,started_at) VALUES(?,?,?,'CHANGE','RUNNING',clock_timestamp())")
        .params(parent, project, analysis)
        .update();
    db.sql(
            "INSERT INTO approved_change(change_job_id,project_id,analysis_id,candidate_revision,candidate_settings,approved_samples) VALUES(?,?,?,?,CAST(? AS jsonb),CAST(? AS jsonb))")
        .params(parent, project, analysis, revision, candidate.toString(), samples.toString())
        .update();
    var payload =
        json.createObjectNode()
            .put("project_id", project.toString())
            .put("change_job_id", parent.toString())
            .put("operation", "BEGIN_CHANGE")
            .put(
                "change_type",
                isRevision ? "SCHEMA_REVISION" : changeSources ? "SOURCE_CHANGE" : "INITIAL")
            .putNull("expected_schema_version")
            .put("target_schema_version", target);
    if (isRevision || publishedAttachment) payload.put("expected_schema_version", previous);
    var ids = payload.putArray("target_project_source_ids");
    var revisions = payload.putArray("target_connector_revisions");
    for (String id : firstTargets) {
      var connector = configs.get(id).get("connector_revision");
      if (connector == null
          || !connector.isIntegralNumber()
          || !connector.canConvertToInt()
          || connector.intValue() < 1) throw new ValidationIncomplete();
      ids.add(id);
      revisions
          .addObject()
          .put("project_source_id", id)
          .put("schema_version", target)
          .put("connector_revision", connector.intValue());
    }
    var additions = payload.putArray("add_project_source_ids");
    if (publishedAttachment) firstTargets.forEach(additions::add);
    var deletions = payload.putArray("delete_project_source_ids");
    for (var id : deleted) {
      deletions.add(id.toString());
      ids.add(id.toString());
    }
    var now = db.sql("SELECT clock_timestamp()").query(Timestamp.class).single().toInstant();
    var command =
        new CommandEnvelope<>(
            1,
            "dataset.apply",
            child.toString(),
            parent.toString(),
            now.toString(),
            now.plusSeconds(window).toString(),
            payload);
    db.sql(
            "INSERT INTO job(job_id,parent_job_id,project_id,analysis_id,job_type,status) VALUES(?,?,?,?,'DATASET_APPLY','QUEUED')")
        .params(child, parent, project, analysis)
        .update();
    db.sql(
            "INSERT INTO outbox(event_id,job_id,message_type,payload,worker_queue) VALUES(?,?,'dataset.apply',CAST(? AS jsonb),'ingestion')")
        .params(UUID.randomUUID(), child, json.writeValueAsString(command))
        .update();
    if (isRevision) {
      repairs.approved(analysis);
      db.sql("UPDATE analysis SET status='APPROVED' WHERE analysis_id=?").param(analysis).update();
      db.sql("UPDATE project SET current_job_id=?,status='APPLYING' WHERE project_id=?")
          .params(parent, project)
          .update();
      return parent;
    }
    mappings.connect(project, targets, configs, target);
    if (changeSources)
      db.sql("UPDATE analysis SET status='APPROVED' WHERE analysis_id=?").param(analysis).update();
    db.sql(
            "UPDATE project SET current_job_id=?,current_analysis_id=?,status='APPLYING' WHERE project_id=?")
        .params(parent, analysis, project)
        .update();
    return parent;
  }

  private UUID publishMetadata(
      CandidateEditing.State state, tools.jackson.databind.JsonNode published, int version) {
    var metadata = published.path("schema_metadata_revision");
    if (!metadata.isIntegralNumber() || !metadata.canConvertToLong() || metadata.longValue() < 0)
      throw new ValidationIncomplete();
    var request =
        json.createObjectNode()
            .put("project_id", state.project().toString())
            .put("operation", "UPDATE_SCHEMA_METADATA")
            .putNull("change_job_id")
            .put("expected_schema_version", version)
            .put("expected_metadata_revision", metadata.longValue());
    var fields = request.putArray("fields");
    for (var f : state.candidate().at("/schema/fields")) {
      var field = (tools.jackson.databind.node.ObjectNode) f.deepCopy();
      fields.add(field.retain("field_id", "display_name", "description", "display_order"));
    }
    var job = datasetCommands.enqueue(state.project(), state.analysis(), null, request);
    db.sql("UPDATE analysis SET status='APPROVED' WHERE analysis_id=?")
        .param(state.analysis())
        .update();
    db.sql("UPDATE project SET current_job_id=?,status='APPLYING' WHERE project_id=?")
        .params(job, state.project())
        .update();
    return job;
  }
}
