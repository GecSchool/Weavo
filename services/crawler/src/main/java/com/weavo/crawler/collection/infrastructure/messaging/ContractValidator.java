package com.weavo.crawler.collection.infrastructure.messaging;

import static com.weavo.worker.infrastructure.messaging.MessageValidation.array;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.bool;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.choice;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.commandType;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.eventType;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.fieldConnectors;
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
import static com.weavo.worker.infrastructure.messaging.MessageValidation.timestamp;
import static com.weavo.worker.infrastructure.messaging.MessageValidation.uuid;

import java.util.HashSet;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * Validates the JSON boundary before data binding can collapse missing and explicit null values.
 */
public final class ContractValidator {
  private static final Set<String> COLLECTION_STATUSES =
      Set.of("SUCCEEDED", "PARTIAL", "FAILED", "CANCELLED");
  private static final Set<String> EXECUTION_REASONS =
      Set.of("INITIAL", "SCHEDULED", "MANUAL", "REVISION", "RECOVERY");
  private static final Set<String> STOP_REASONS =
      Set.of(
          "TIME_LIMIT",
          "END_OF_LIST",
          "NO_CHANGE",
          "NAVIGATION_FAILED",
          "ACCESS_BLOCKED",
          "TECHNICAL_FAILURE",
          "EMPTY_LIST",
          "CANCELLED");

  private ContractValidator() {}

  public static void validateCommand(JsonNode root) {
    String type = commandType(root);
    JsonNode payload = root.get("payload");
    switch (type) {
      case "collection.execute" -> collectionExecute(payload, "$.payload");
      default -> invalid("$.command_type");
    }
  }

  public static void validateEvent(JsonNode root) {
    String type = eventType(root);
    JsonNode payload = root.get("payload");
    switch (type) {
      case "collection.completed" -> collectionCompleted(payload, "$.payload");
      case "job.issue.detected" -> issueDetected(payload, "$.payload");
      default -> invalid("$.event_type");
    }
  }

  private static void collectionExecute(JsonNode payload, String path) {
    uuid(member(payload, "source_id", path, false), path + ".source_id", false);
    String executionReason =
        choice(
            member(payload, "execution_reason", path, false),
            path + ".execution_reason",
            EXECUTION_REASONS);
    positiveInt(
        member(payload, "max_duration_seconds", path, false), path + ".max_duration_seconds");
    positive(
        member(payload, "navigation_revision", path, false), path + ".navigation_revision", false);
    navigation(member(payload, "navigation", path, false), path + ".navigation");
    JsonNode projects = array(member(payload, "projects", path, false), path + ".projects");
    if (projects.isEmpty()) {
      invalid(path + ".projects");
    }
    boolean hasFullCollection = false;
    Set<String> projectSourceIds = new HashSet<>();
    for (int i = 0; i < projects.size(); i++) {
      String itemPath = path + ".projects[" + i + "]";
      JsonNode project = object(projects.get(i), itemPath, false);
      uuid(member(project, "project_id", itemPath, false), itemPath + ".project_id", false);
      uuid(
          member(project, "project_source_id", itemPath, false),
          itemPath + ".project_source_id",
          false);
      if (!projectSourceIds.add(project.get("project_source_id").stringValue())) {
        invalid(itemPath + ".project_source_id");
      }
      positive(
          member(project, "schema_version", itemPath, false), itemPath + ".schema_version", false);
      positive(
          member(project, "connector_revision", itemPath, false),
          itemPath + ".connector_revision",
          false);
      String mode =
          choice(
              member(project, "collection_mode", itemPath, false),
              itemPath + ".collection_mode",
              Set.of("FULL", "INCREMENTAL"));
      if (executionReason.equals("REVISION") && !mode.equals("FULL")) {
        invalid(itemPath + ".collection_mode");
      }
      hasFullCollection |= mode.equals("FULL");
      JsonNode projectSchema = member(project, "schema", itemPath, false);
      schema(projectSchema, itemPath + ".schema", false);
      var connectors = member(project, "field_connectors", itemPath, false);
      fieldConnectors(connectors, itemPath + ".field_connectors");
      requireCompleteConnectors(projectSchema.get("fields"), connectors, itemPath);
      JsonNode latest = member(project, "latest_records", itemPath, false);
      latestRecords(latest, projectSchema, itemPath + ".latest_records");
      if ((mode.equals("FULL") && !latest.isEmpty())
          || (mode.equals("INCREMENTAL") && latest.isEmpty())) {
        invalid(itemPath + ".latest_records");
      }
    }
    int maximumDuration = "SCHEDULED".equals(executionReason) ? 300 : 60;
    if (hasFullCollection) {
      maximumDuration = "INITIAL".equals(executionReason) ? 600 : 300;
    }
    if (payload.get("max_duration_seconds").intValue() > maximumDuration) {
      invalid(path + ".max_duration_seconds");
    }
  }

  private static void requireCompleteConnectors(
      JsonNode fields, JsonNode connectors, String itemPath) {
    Set<String> unmatched = new HashSet<>();
    fields.forEach(field -> unmatched.add(field.get("field_id").stringValue()));
    for (JsonNode connector : connectors) {
      if (!unmatched.remove(connector.get("field_id").stringValue())) {
        invalid(itemPath + ".field_connectors");
      }
    }
    if (!unmatched.isEmpty()) {
      invalid(itemPath + ".field_connectors");
    }
  }

  private static void collectionCompleted(JsonNode payload, String path) {
    uuid(member(payload, "attempt_id", path, false), path + ".attempt_id", false);
    uuid(member(payload, "source_id", path, false), path + ".source_id", false);
    positive(
        member(payload, "navigation_revision", path, false), path + ".navigation_revision", false);
    choice(member(payload, "status", path, false), path + ".status", COLLECTION_STATUSES);
    choice(member(payload, "stop_reason", path, false), path + ".stop_reason", STOP_REASONS);
    timestamp(member(payload, "started_at", path, false), path + ".started_at", false);
    timestamp(member(payload, "finished_at", path, false), path + ".finished_at", false);
    nonnegative(member(payload, "list_item_count", path, true), path + ".list_item_count", true);
    JsonNode snapshotRef = member(payload, "snapshot_ref", path, true);
    objectReference(snapshotRef, path + ".snapshot_ref", true);
    JsonNode results =
        array(member(payload, "project_results", path, false), path + ".project_results");
    for (int i = 0; i < results.size(); i++) {
      String itemPath = path + ".project_results[" + i + "]";
      JsonNode result = object(results.get(i), itemPath, false);
      uuid(member(result, "project_id", itemPath, false), itemPath + ".project_id", false);
      uuid(
          member(result, "project_source_id", itemPath, false),
          itemPath + ".project_source_id",
          false);
      positive(
          member(result, "schema_version", itemPath, false), itemPath + ".schema_version", false);
      positive(
          member(result, "connector_revision", itemPath, false),
          itemPath + ".connector_revision",
          false);
      choice(member(result, "status", itemPath, false), itemPath + ".status", COLLECTION_STATUSES);
      JsonNode canIngest = member(result, "can_ingest", itemPath, false);
      bool(canIngest, itemPath + ".can_ingest");
      if (canIngest.booleanValue() && snapshotRef.isNull()) {
        invalid(itemPath + ".can_ingest");
      }
      nonnegative(
          member(result, "normal_extracted_record_count", itemPath, true),
          itemPath + ".normal_extracted_record_count",
          true);
      if (result.has("null_skipped_record_count")) {
        positive(
            result.get("null_skipped_record_count"),
            itemPath + ".null_skipped_record_count",
            false);
      }
      messageError(member(result, "error", itemPath, true), itemPath + ".error", true);
    }
    messageError(member(payload, "error", path, true), path + ".error", true);
  }

  private static void issueDetected(JsonNode payload, String path) {
    choice(
        member(payload, "reporting_service", path, false),
        path + ".reporting_service",
        Set.of("CRAWLER"));
    uuid(member(payload, "attempt_id", path, false), path + ".attempt_id", false);
    String scope =
        choice(
            member(payload, "scope", path, false),
            path + ".scope",
            Set.of("SOURCE", "PROJECT_SOURCE"));
    uuid(member(payload, "source_id", path, false), path + ".source_id", false);
    JsonNode project = member(payload, "project_id", path, true);
    JsonNode projectSource = member(payload, "project_source_id", path, true);
    JsonNode connector = member(payload, "connector_revision", path, true);
    boolean sourceScope = scope.equals("SOURCE");
    uuid(project, path + ".project_id", sourceScope);
    uuid(projectSource, path + ".project_source_id", sourceScope);
    positive(connector, path + ".connector_revision", sourceScope);
    if (sourceScope && (!project.isNull() || !projectSource.isNull() || !connector.isNull())) {
      invalid(path + ".scope");
    }
    JsonNode fields = array(member(payload, "field_ids", path, false), path + ".field_ids");
    if (sourceScope && !fields.isEmpty()) {
      invalid(path + ".field_ids");
    }
    for (int i = 0; i < fields.size(); i++) {
      uuid(fields.get(i), path + ".field_ids[" + i + "]", false);
    }
    positive(member(payload, "schema_version", path, true), path + ".schema_version", sourceScope);
    positive(
        member(payload, "navigation_revision", path, false), path + ".navigation_revision", false);
    messageError(member(payload, "error", path, false), path + ".error", false);
  }
}
