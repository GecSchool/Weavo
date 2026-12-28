package com.weavo.control.analysis.application;

import com.weavo.control.collection.application.ActiveConnectors;
import com.weavo.control.collection.infrastructure.CollectionInputs;
import com.weavo.siteaccess.rule.Navigation;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
public class RevisionCandidates {
  @org.springframework.web.bind.annotation.ResponseStatus(
      org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE)
  public static class SchemaUnavailable extends RuntimeException {
    SchemaUnavailable(RuntimeException cause) {
      super("Published schema unavailable", cause);
    }
  }

  private final JdbcClient db;
  private final ObjectMapper json;
  private final ActiveConnectors connectors;
  private final CollectionInputs inputs;
  private final CandidateEditing edits;
  private final TransactionTemplate tx;
  private final ProjectSchemaReviews reviews;

  public RevisionCandidates(
      JdbcClient db,
      ObjectMapper json,
      ActiveConnectors connectors,
      CollectionInputs inputs,
      CandidateEditing edits,
      TransactionTemplate tx,
      ProjectSchemaReviews reviews) {
    this.reviews = reviews;
    this.db = db;
    this.json = json;
    this.connectors = connectors;
    this.inputs = inputs;
    this.edits = edits;
    this.tx = tx;
  }

  public JsonNode published(UUID project) {
    try {
      return inputs.publishedSchema(project);
    } catch (IllegalStateException | IllegalArgumentException unavailable) {
      throw new SchemaUnavailable(unavailable);
    }
  }

  public JsonNode beforeApproval(UUID owner, UUID project, UUID analysis) {
    boolean required =
        db.sql(
                """
                SELECT EXISTS(SELECT 1 FROM analysis a
                  JOIN project p USING(project_id) WHERE p.owner_id=? AND p.project_id=? AND a.analysis_id=?
                  AND p.status NOT IN ('DELETING','DELETE_FAILED') AND a.status<>'APPROVED'
                  AND (EXISTS(SELECT 1 FROM revision_candidate_baseline b WHERE b.analysis_id=a.analysis_id)
                    OR EXISTS(SELECT 1 FROM job j JOIN source_repair d ON d.analysis_job_id=j.job_id WHERE j.analysis_id=a.analysis_id AND d.status='APPROVAL_REQUIRED'))
                  AND NOT EXISTS(SELECT 1 FROM approved_change c WHERE c.analysis_id=a.analysis_id))
                """)
            .params(owner, project, analysis)
            .query(Boolean.class)
            .single();
    return required ? published(project) : null;
  }

  private record ProjectState(String status, UUID previous, UUID job) {}

  public InitialAnalysisService.Result start(
      UUID owner, UUID project, Set<UUID> requested, UUID reviewJob) {
    return start(owner, project, requested, reviewJob, false);
  }

  public InitialAnalysisService.Result attach(UUID owner, UUID project, Set<UUID> requested) {
    return start(owner, project, requested, null, true);
  }

  private InitialAnalysisService.Result start(
      UUID owner, UUID project, Set<UUID> requested, UUID reviewJob, boolean attachment) {
    if (!db.sql(
            "SELECT EXISTS(SELECT 1 FROM project WHERE project_id=? AND owner_id=? AND status NOT IN ('DELETING','DELETE_FAILED'))")
        .params(project, owner)
        .query(Boolean.class)
        .single()) return InitialAnalysisService.Rejection.PROJECT_NOT_FOUND;
    if (reviewJob != null) {
      var replay = reviews.replay(project, reviewJob, requested);
      if (replay != null) return replay;
      if (!reviews.marked(project, reviewJob))
        return InitialAnalysisService.Rejection.INVALID_SOURCES;
    }
    var published = published(project);
    return tx.execute(t -> {
      var state =
          db.sql(
                  "SELECT status,current_analysis_id,current_job_id FROM project WHERE project_id=? AND owner_id=? FOR UPDATE")
              .params(project, owner)
              .query((r, n) ->
                  new ProjectState(
                      r.getString(1), r.getObject(2, UUID.class), r.getObject(3, UUID.class)))
              .optional()
              .orElse(null);
      if (state == null || Set.of("DELETING", "DELETE_FAILED").contains(state.status))
        return InitialAnalysisService.Rejection.PROJECT_NOT_FOUND;
      if (reviewJob != null) {
        var replay = reviews.replay(project, reviewJob, requested);
        if (replay != null) return replay;
      }
      if (!state.status.equals("ACTIVE") || state.job != null)
        return InitialAnalysisService.Rejection.INVALID_STATE;
      int version = published.get("schema_version").intValue();
      var sources = active(project, version);
      if ((!attachment && sources.isEmpty())
          || !Set.copyOf(sources.propertyNames())
              .equals(
                  requested.stream()
                      .map(UUID::toString)
                      .collect(java.util.stream.Collectors.toSet())))
        return InitialAnalysisService.Rejection.INVALID_SOURCES;
      if (reviewJob != null
          && (!reviews.current(project, reviewJob, published, sources)
              || db.sql(
                      "SELECT EXISTS(SELECT 1 FROM approved_change WHERE project_id=? AND end_confirmed_at IS NULL)")
                  .param(project)
                  .query(Boolean.class)
                  .single())) return InitialAnalysisService.Rejection.INVALID_STATE;
      if (state.previous != null) {
        var existing =
            db.sql(
                    "SELECT b.start_job_id FROM revision_candidate_baseline b JOIN analysis a USING(analysis_id) WHERE a.analysis_id=? AND a.status='READY' AND a.mode=?")
                .params(state.previous, attachment ? "SOURCE_ATTACHMENT" : "SCHEMA_REVISION")
                .query(UUID.class)
                .optional();
        if (existing.isPresent() && reviewJob != null)
          return new InitialAnalysisService.InProgress(state.previous, existing.get());
        if (existing.isPresent())
          return new InitialAnalysisService.Accepted(state.previous, existing.get());
      }
      var candidate = json.createObjectNode();
      candidate.set("schema", published.get("schema"));
      var configs = candidate.putArray("source_configs");
      candidate.putArray("candidate_mappings");
      candidate.putArray("excluded_project_source_ids");
      var schemaIds =
          CandidatePatch.index(published.path("schema").path("fields"), "field_id").keySet();
      for (var id : sources.propertyNames()) {
        var link = sources.get(id);
        var config =
            configs
                .addObject()
                .put("project_source_id", id)
                .put(
                    "connector_revision",
                    Math.addExact(link.get("connector_revision").intValue(), attachment ? 0 : 1));
        config.set("navigation", link.get("navigation"));
        config.set("field_connectors", link.get("field_connectors"));
        if (!CandidatePatch.index(config.get("field_connectors"), "field_id")
            .keySet()
            .equals(schemaIds)) return InitialAnalysisService.Rejection.INVALID_STATE;
      }
      var analysis = UUID.randomUUID();
      db.sql(
              "INSERT INTO analysis(analysis_id,project_id,mode,current_revision,candidate_settings,status) VALUES(?,?,?,1,CAST(? AS jsonb),'READY')")
          .params(
              analysis,
              project,
              attachment ? "SOURCE_ATTACHMENT" : "SCHEMA_REVISION",
              candidate.toString())
          .update();
      db.sql("UPDATE project SET current_analysis_id=? WHERE project_id=?")
          .params(analysis, project)
          .update();
      if (!attachment)
        for (var id : requested)
          db.sql(
                  "INSERT INTO source_validation(analysis_id,candidate_revision,project_source_id,validation_status,result_status) VALUES(?,1,?,'PENDING','PENDING')")
              .params(analysis, id)
              .update();
      var locked = edits.lock(project, analysis, owner);
      var job =
          attachment
              ? snapshotJob(project, analysis)
              : edits.enqueue(
                  locked,
                  1,
                  candidate,
                  "REVALIDATE",
                  Set.copyOf(sources.propertyNames()),
                  edits.sources(locked));
      db.sql(
              "INSERT INTO revision_candidate_baseline VALUES(?,?,?, ?,CAST(? AS jsonb),CAST(? AS jsonb))")
          .param(analysis)
          .param(state.previous)
          .param(job)
          .param(version)
          .param(published.get("schema").toString())
          .param(sources.toString())
          .update();
      if (reviewJob != null) reviews.link(project, reviewJob, analysis);
      return new InitialAnalysisService.Accepted(analysis, job);
    });
  }

  private UUID snapshotJob(UUID project, UUID analysis) {
    var job = UUID.randomUUID();
    db.sql(
            "INSERT INTO job(job_id,project_id,analysis_id,job_type,status,started_at,completed_at) VALUES(?,?,?,'ANALYSIS','SUCCEEDED',clock_timestamp(),clock_timestamp())")
        .params(job, project, analysis)
        .update();
    return job;
  }

  ObjectNode active(UUID project, int version) {
    var sources = json.createObjectNode();
    db.sql(
            """
            SELECT ps.project_source_id,ps.source_id,ps.connector_revision,ss.navigation_revision,ss.list_navigation_rules
            FROM project_source ps JOIN shared_source ss USING(source_id)
            WHERE ps.project_id=? AND ps.status='ACTIVE' ORDER BY ps.project_source_id FOR SHARE OF ps,ss
            """)
        .param(project)
        .query((r, n) -> {
          var id = r.getObject(1, UUID.class);
          int revision = r.getInt(3);
          var entry =
              sources
                  .putObject(id.toString())
                  .put("source_id", r.getString(2))
                  .put("connector_revision", revision)
                  .put("navigation_revision", r.getInt(4));
          entry.set("navigation", json.readTree(r.getString(5)));
          entry.set("field_connectors", connectors.load(id, version, revision));
          return true;
        })
        .list();
    return sources;
  }

  record ApprovalVersion(int version, boolean metadataOnly) {}

  ApprovalVersion checkApproval(CandidateEditing.State state, JsonNode published) {
    record Base(int version, JsonNode schema, JsonNode sources) {}
    var base =
        db.sql(
                "SELECT published_version,published_schema,active_sources FROM revision_candidate_baseline WHERE analysis_id=?")
            .param(state.analysis())
            .query((r, n) ->
                new Base(r.getInt(1), json.readTree(r.getString(2)), json.readTree(r.getString(3))))
            .single();
    if (published == null
        || published.path("schema_version").asInt() != base.version
        || !CandidatePatch.index(base.schema.path("fields"), "field_id")
            .equals(CandidatePatch.index(published.path("schema").path("fields"), "field_id"))
        || !base.sources.equals(active(state.project(), base.version)))
      throw new CandidateEditing.Conflict(state.revision());
    var reviewJob = reviews.origin(state.analysis());
    if (reviewJob.isPresent()
        && !reviews.current(state.project(), reviewJob.get(), published, base.sources))
      throw new CandidateEditing.Conflict(state.revision());
    var configs =
        CandidatePatch.index(state.candidate().get("source_configs"), "project_source_id");
    if (state.mode().equals("SOURCE_ATTACHMENT")) {
      if (!structure(base.schema).equals(structure(state.candidate().get("schema")))
          || !configs.keySet().containsAll(base.sources.propertyNames()))
        throw new CandidateApproval.ValidationIncomplete();
      for (var id : base.sources.propertyNames()) {
        var old = base.sources.get(id);
        var config = configs.get(id);
        if (!config.get("navigation").equals(old.get("navigation"))
            || !config.get("field_connectors").equals(old.get("field_connectors"))
            || !config.get("connector_revision").equals(old.get("connector_revision")))
          throw new CandidateApproval.ValidationIncomplete();
      }
      return new ApprovalVersion(base.version, false);
    }
    if (!configs.keySet().equals(Set.copyOf(base.sources.propertyNames()))
        || !state.candidate().path("excluded_project_source_ids").isEmpty())
      throw new CandidateApproval.ValidationIncomplete();
    for (var id : configs.keySet()) {
      var config = configs.get(id);
      var original = base.sources.path(id);
      if (!json.treeToValue(original.path("navigation"), Navigation.class)
              .hasSameSourceAs(json.treeToValue(config.get("navigation"), Navigation.class))
          || config.path("connector_revision").asLong()
              != 1L + original.path("connector_revision").asLong())
        throw new CandidateApproval.ValidationIncomplete();
    }
    var proposed = state.candidate().get("schema");
    boolean metadataOnly = structure(base.schema).equals(structure(proposed));
    if (metadataOnly) {
      if (base.schema.equals(proposed) || reviewJob.isPresent())
        throw new CandidateApproval.ValidationIncomplete();
      for (var id : configs.keySet()) {
        var current = base.sources.get(id);
        var config = configs.get(id);
        if (!json.treeToValue(current.get("navigation"), Navigation.class)
                .equals(json.treeToValue(config.get("navigation"), Navigation.class))
            || !CandidatePatch.index(current.get("field_connectors"), "field_id")
                .equals(CandidatePatch.index(config.get("field_connectors"), "field_id")))
          throw new CandidateApproval.ValidationIncomplete();
      }
    }
    return new ApprovalVersion(base.version, metadataOnly);
  }

  private static Map<String, JsonNode> structure(JsonNode schema) {
    var shape = new HashMap<String, JsonNode>();
    for (var field : schema.path("fields"))
      shape.put(
          field.get("field_id").stringValue(),
          ((ObjectNode) field).deepCopy().retain("type", "nullable", "api_name"));
    return shape;
  }
}
