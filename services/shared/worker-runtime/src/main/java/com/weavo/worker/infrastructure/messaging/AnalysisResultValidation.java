package com.weavo.worker.infrastructure.messaging;

import static com.weavo.worker.infrastructure.messaging.MessageValidation.array;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.bool;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.choice;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.fieldConnectors;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.invalid;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.member;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.messageError;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.navigation;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.nonnegative;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.object;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.objectReference;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.positive;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.schema;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.text;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.uuid;

import java.util.Set;
import tools.jackson.databind.JsonNode;

public final class AnalysisResultValidation {
  private AnalysisResultValidation() {}

  public static final Set<String> PURPOSES =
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

  public static void analysisCompleted(JsonNode payload, String path) {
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

  public static void candidate(JsonNode candidate, String path) {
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
}
