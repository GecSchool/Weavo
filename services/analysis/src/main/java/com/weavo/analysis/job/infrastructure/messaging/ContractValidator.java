package com.weavo.analysis.job.infrastructure.messaging;

import static com.weavo.worker.infrastructure.messaging.MessageValidation.array;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.bool;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.choice;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.commandType;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.eventType;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.fieldConnectors;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.httpUrl;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.invalid;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.latestRecords;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.member;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.messageError;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.navigation;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.nonnegative;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.object;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.objectReference;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.positive;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.positiveInt;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.schema;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.text;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.uuid;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * Validates the JSON boundary before data binding can collapse missing and explicit null values.
 */
public final class ContractValidator {
  private static final Set<String> PURPOSES =
      Set.of(
          "INITIAL",
          "RETRY_SOURCE",
          "ADD_SOURCE",
          "REVALIDATE",
          "REPAIR_NAVIGATION",
          "REPAIR_CONNECTOR",
          "RECHECK_SOURCE");
  private static final Set<String> ANALYSIS_STATUSES =
      Set.of("SUCCEEDED", "PARTIAL", "FAILED", "SKIPPED");
  private static final Set<String> VALIDATION_STATUSES = Set.of("PASSED", "FAILED", "UNVERIFIABLE");

  private ContractValidator() {}

  public static void validateCommand(JsonNode root) {
    String type = commandType(root);
    JsonNode payload = root.get("payload");
    switch (type) {
      case "analysis.execute" -> analysisExecute(payload, "$.payload");
      default -> invalid("$.command_type");
    }
  }

  public static void validateEvent(JsonNode root) {
    String type = eventType(root);
    JsonNode payload = root.get("payload");
    switch (type) {
      case "analysis.completed" -> analysisCompleted(payload, "$.payload");
      default -> invalid("$.event_type");
    }
  }

  private static void analysisExecute(JsonNode payload, String path) {
    uuid(member(payload, "analysis_id", path, false), path + ".analysis_id", false);
    String purpose = choice(member(payload, "purpose", path, false), path + ".purpose", PURPOSES);
    JsonNode projectId = member(payload, "project_id", path, true);
    uuid(projectId, path + ".project_id", purpose.equals("REPAIR_NAVIGATION"));
    positive(member(payload, "revision", path, false), path + ".revision", false);
    positiveInt(
        member(payload, "max_duration_seconds", path, false), path + ".max_duration_seconds");
    if (purpose.equals("INITIAL") && payload.get("max_duration_seconds").intValue() > 300) {
      invalid(path + ".max_duration_seconds");
    }

    JsonNode sources = payload.get("sources");
    boolean needsSources =
        Set.of("INITIAL", "RETRY_SOURCE", "ADD_SOURCE", "REVALIDATE", "RECHECK_SOURCE")
            .contains(purpose);
    if (sources == null) {
      if (needsSources) {
        invalid(path + ".sources");
      }
    } else {
      array(sources, path + ".sources");
      if ((needsSources && sources.isEmpty())
          || (purpose.equals("RECHECK_SOURCE") && sources.size() != 1)) {
        invalid(path + ".sources");
      }
    }
    for (int i = 0; sources != null && i < sources.size(); i++) {
      String itemPath = path + ".sources[" + i + "]";
      JsonNode source = object(sources.get(i), itemPath, false);
      uuid(
          member(source, "project_source_id", itemPath, false),
          itemPath + ".project_source_id",
          false);
      uuid(member(source, "source_id", itemPath, true), itemPath + ".source_id", true);
      httpUrl(member(source, "url", itemPath, false), itemPath + ".url");
    }
    JsonNode collectionPurpose = payload.get("collection_purpose");
    if (purpose.equals("INITIAL")) {
      text(collectionPurpose, path + ".collection_purpose");
    } else if (collectionPurpose != null && !collectionPurpose.isNull()) {
      text(collectionPurpose, path + ".collection_purpose");
    }

    boolean repair = purpose.equals("REPAIR_NAVIGATION") || purpose.equals("REPAIR_CONNECTOR");
    JsonNode candidate = payload.get("current_candidate");
    if ((repair
            || Set.of("RETRY_SOURCE", "ADD_SOURCE", "REVALIDATE", "RECHECK_SOURCE")
                .contains(purpose))
        && (candidate == null || candidate.isNull())) {
      invalid(path + ".current_candidate");
    }
    if (candidate != null && !candidate.isNull()) {
      candidate(candidate, path + ".current_candidate");
      if (Set.of("ADD_SOURCE", "REVALIDATE", "RECHECK_SOURCE").contains(purpose)
          && candidate.get("schema").isNull()) {
        invalid(path + ".current_candidate.schema");
      }
      if (purpose.equals("RECHECK_SOURCE") && candidate.get("source_configs").isEmpty()) {
        invalid(path + ".current_candidate.source_configs");
      }
    }
    JsonNode baselines = payload.get("recovery_baselines");
    if (baselines != null) {
      array(baselines, path + ".recovery_baselines");
    }
    for (int i = 0; baselines != null && i < baselines.size(); i++) {
      recoveryBaseline(baselines.get(i), path + ".recovery_baselines[" + i + "]");
    }
    JsonNode context = payload.get("failure_context");
    if (context != null && !context.isNull()) {
      failureContext(context, path + ".failure_context", purpose.equals("RECHECK_SOURCE"));
    }
    if (repair && (baselines == null || baselines.isEmpty())) {
      invalid(path + ".recovery_baselines");
    }
    if ((repair || purpose.equals("RECHECK_SOURCE")) && (context == null || context.isNull())) {
      invalid(path + ".failure_context");
    }
    JsonNode refs = payload.get("intermediate_refs");
    if (refs == null && purpose.equals("RETRY_SOURCE")) {
      invalid(path + ".intermediate_refs");
    }
    if (refs != null) {
      array(refs, path + ".intermediate_refs");
    }
    for (int i = 0; refs != null && i < refs.size(); i++) {
      String itemPath = path + ".intermediate_refs[" + i + "]";
      JsonNode item = object(refs.get(i), itemPath, false);
      uuid(
          member(item, "project_source_id", itemPath, false),
          itemPath + ".project_source_id",
          false);
      objectReference(
          member(item, "intermediate_ref", itemPath, false), itemPath + ".intermediate_ref", false);
    }
  }

  /** Checks relationships between the typed rule sets after validation of their JSON shape. */
  static void validateRepairTargets(Messages.AnalysisExecute command) {
    if (command.purpose().equals("RECHECK_SOURCE")) {
      validateRecheckTarget(command);
      return;
    }
    boolean shared = command.purpose().equals("REPAIR_NAVIGATION");
    if (!shared && !command.purpose().equals("REPAIR_CONNECTOR")) {
      return;
    }
    var configs = command.currentCandidate().sourceConfigs();
    var baselines = command.recoveryBaselines();
    var failure = command.failureContext();
    if (!failure.scope().equals(shared ? "SOURCE" : "PROJECT_SOURCE")) {
      invalid("$.payload.failure_context.scope");
    }
    if (configs.size() != baselines.size() || (!shared && baselines.size() != 1)) {
      invalid("$.payload.current_candidate.source_configs");
    }
    Map<String, Messages.SourceConfig> configsBySource = new HashMap<>();
    var navigation = configs.getFirst().navigation();
    for (var config : configs) {
      if (configsBySource.putIfAbsent(config.projectSourceId(), config) != null) {
        invalid("$.payload.current_candidate.source_configs");
      }
      if (shared && !navigation.hasSameSourceAs(config.navigation())) {
        invalid("$.payload.current_candidate.source_configs.navigation");
      }
    }
    for (var baseline : baselines) {
      var config = configsBySource.remove(baseline.projectSourceId());
      if (config == null || !baseline.connectorRevision().equals(config.connectorRevision())) {
        invalid("$.payload.recovery_baselines");
      }
      if (!shared
          && (!baseline.projectId().equals(command.projectId())
              || !baseline.projectId().equals(failure.projectId())
              || !baseline.projectSourceId().equals(failure.projectSourceId()))) {
        invalid("$.payload.failure_context");
      }
    }
  }

  private static void validateRecheckTarget(Messages.AnalysisExecute command) {
    var target = command.sources().getFirst();
    var failure = command.failureContext();
    if (failure.scope().equals("PROJECT_SOURCE")
        && (!command.projectId().equals(failure.projectId())
            || !target.projectSourceId().equals(failure.projectSourceId()))) {
      invalid("$.payload.failure_context");
    }
    if (!java.util.Objects.equals(failure.sourceId(), target.sourceId())) {
      invalid("$.payload.failure_context.source_id");
    }
    long configs =
        command.currentCandidate().sourceConfigs().stream()
            .filter(config -> config.projectSourceId().equals(target.projectSourceId()))
            .count();
    if (configs != 1) {
      invalid("$.payload.current_candidate.source_configs");
    }
  }

  private static void analysisCompleted(JsonNode payload, String path) {
    uuid(member(payload, "attempt_id", path, false), path + ".attempt_id", false);
    uuid(member(payload, "analysis_id", path, false), path + ".analysis_id", false);
    String purpose = choice(member(payload, "purpose", path, false), path + ".purpose", PURPOSES);
    uuid(
        member(payload, "project_id", path, true),
        path + ".project_id",
        purpose.equals("REPAIR_NAVIGATION"));
    positive(member(payload, "revision", path, false), path + ".revision", false);
    String status =
        choice(member(payload, "status", path, false), path + ".status", ANALYSIS_STATUSES);
    JsonNode sampleCount = payload.get("recommendation_sample_count");
    String sampleCountPath = path + ".recommendation_sample_count";
    nonnegative(sampleCount, sampleCountPath, true);
    if (sampleCount != null
        && !sampleCount.isNull()
        && (sampleCount.longValue() > 50
            || !Set.of("INITIAL", "RETRY_SOURCE").contains(purpose)
            || !Set.of("SUCCEEDED", "PARTIAL").contains(status))) {
      invalid(sampleCountPath);
    }
    bool(member(payload, "schema_change_required", path, false), path + ".schema_change_required");
    JsonNode candidate = member(payload, "candidate", path, true);
    if (!candidate.isNull()) {
      candidate(candidate, path + ".candidate");
    }
    JsonNode results =
        array(member(payload, "source_results", path, false), path + ".source_results");
    for (int i = 0; i < results.size(); i++) {
      String itemPath = path + ".source_results[" + i + "]";
      JsonNode result = object(results.get(i), itemPath, false);
      uuid(
          member(result, "project_source_id", itemPath, false),
          itemPath + ".project_source_id",
          false);
      String resultStatus =
          choice(
              member(result, "status", itemPath, false), itemPath + ".status", ANALYSIS_STATUSES);
      String validationStatus =
          choice(
              member(result, "validation_status", itemPath, false),
              itemPath + ".validation_status",
              VALIDATION_STATUSES);
      objectReference(
          member(result, "sample_ref", itemPath, true),
          itemPath + ".sample_ref",
          !validationStatus.equals("PASSED"));
      messageError(member(result, "error", itemPath, true), itemPath + ".error", true);
      objectReference(
          member(result, "intermediate_ref", itemPath, true),
          itemPath + ".intermediate_ref",
          !(Set.of("INITIAL", "RETRY_SOURCE").contains(purpose)
              && resultStatus.equals("SUCCEEDED")));
    }
    messageError(member(payload, "error", path, true), path + ".error", true);
  }

  private static void candidate(JsonNode candidate, String path) {
    object(candidate, path, false);
    schema(member(candidate, "schema", path, true), path + ".schema", true);
    JsonNode configs =
        array(member(candidate, "source_configs", path, false), path + ".source_configs");
    for (int i = 0; i < configs.size(); i++) {
      String itemPath = path + ".source_configs[" + i + "]";
      JsonNode config = object(configs.get(i), itemPath, false);
      uuid(
          member(config, "project_source_id", itemPath, false),
          itemPath + ".project_source_id",
          false);
      navigation(member(config, "navigation", itemPath, false), itemPath + ".navigation");
      positive(
          member(config, "connector_revision", itemPath, false),
          itemPath + ".connector_revision",
          false);
      fieldConnectors(
          member(config, "field_connectors", itemPath, false), itemPath + ".field_connectors");
    }
    JsonNode excluded =
        array(
            member(candidate, "excluded_project_source_ids", path, false),
            path + ".excluded_project_source_ids");
    for (int i = 0; i < excluded.size(); i++) {
      uuid(excluded.get(i), path + ".excluded_project_source_ids[" + i + "]", false);
    }
    JsonNode mappings =
        array(member(candidate, "candidate_mappings", path, false), path + ".candidate_mappings");
    for (int i = 0; i < mappings.size(); i++) {
      String itemPath = path + ".candidate_mappings[" + i + "]";
      JsonNode mapping = object(mappings.get(i), itemPath, false);
      uuid(
          member(mapping, "project_source_id", itemPath, false),
          itemPath + ".project_source_id",
          false);
      objectReference(
          member(mapping, "intermediate_ref", itemPath, false),
          itemPath + ".intermediate_ref",
          false);
      text(member(mapping, "candidate_key", itemPath, false), itemPath + ".candidate_key");
      uuid(member(mapping, "field_id", itemPath, false), itemPath + ".field_id", false);
    }
  }

  private static void recoveryBaseline(JsonNode baseline, String path) {
    object(baseline, path, false);
    uuid(member(baseline, "project_id", path, false), path + ".project_id", false);
    uuid(member(baseline, "project_source_id", path, false), path + ".project_source_id", false);
    positive(member(baseline, "schema_version", path, false), path + ".schema_version", false);
    positive(
        member(baseline, "connector_revision", path, false), path + ".connector_revision", false);
    JsonNode baselineSchema = member(baseline, "schema", path, false);
    schema(baselineSchema, path + ".schema", false);
    latestRecords(
        member(baseline, "latest_records", path, false), baselineSchema, path + ".latest_records");
    objectReference(
        member(baseline, "approved_sample_ref", path, true), path + ".approved_sample_ref", true);
    fieldConnectors(member(baseline, "field_connectors", path, false), path + ".field_connectors");
  }

  private static void failureContext(JsonNode context, String path, boolean recheck) {
    object(context, path, false);
    uuid(member(context, "source_job_id", path, false), path + ".source_job_id", false);
    String scope =
        choice(
            member(context, "scope", path, false),
            path + ".scope",
            Set.of("SOURCE", "PROJECT_SOURCE"));
    boolean unshared = recheck && scope.equals("PROJECT_SOURCE");
    uuid(member(context, "source_id", path, unshared), path + ".source_id", unshared);
    uuid(member(context, "project_id", path, true), path + ".project_id", scope.equals("SOURCE"));
    uuid(
        member(context, "project_source_id", path, true),
        path + ".project_source_id",
        scope.equals("SOURCE"));
    JsonNode ids = array(member(context, "field_ids", path, false), path + ".field_ids");
    for (int i = 0; i < ids.size(); i++) {
      uuid(ids.get(i), path + ".field_ids[" + i + "]", false);
    }
    messageError(member(context, "error", path, false), path + ".error", false);
  }
}
