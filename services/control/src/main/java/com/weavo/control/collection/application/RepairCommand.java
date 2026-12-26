package com.weavo.control.collection.application;

import static com.weavo.worker.infrastructure.messaging.MessageValidation.*;

import com.weavo.control.collection.infrastructure.CollectionInputs;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** 공개 또는 승인 준비 중인 규칙과 해당 규칙의 비교 기준으로 복구 분석 요청을 구성한다. */
final class RepairCommand {
  private RepairCommand() {}

  static ObjectNode build(
      ObjectMapper json,
      UUID analysis,
      RepairRequests.Failure failure,
      List<RepairRequests.Connection> targets,
      Map<UUID, CollectionInputs.Input> inputs) {
    boolean shared = failure.shared();
    if (targets.isEmpty() || (!shared && targets.size() != 1)) invalid("$.recovery_baselines");
    navigation(failure.navigation(), "$.current_candidate.navigation");
    var payload =
        json.createObjectNode()
            .put("analysis_id", analysis.toString())
            .put("purpose", shared ? "REPAIR_NAVIGATION" : "REPAIR_CONNECTOR")
            .put("revision", 1)
            .put("max_duration_seconds", 300);
    if (shared) payload.putNull("project_id");
    else payload.put("project_id", failure.project().toString());
    payload.putArray("sources");
    payload.putArray("intermediate_refs");
    var candidate = payload.putObject("current_candidate");
    candidate.putNull("schema");
    candidate.putArray("excluded_project_source_ids");
    candidate.putArray("candidate_mappings");
    var configs = candidate.putArray("source_configs");
    var baselines = payload.putArray("recovery_baselines");
    var affected = context(payload, failure);
    var links = new HashSet<UUID>();
    boolean missing = false;
    for (var target : targets) {
      if (!links.add(target.link()) || target.revision() < 1 || target.version() < 1)
        invalid("$.current_candidate.source_configs");
      if (!shared
          && (!target.link().equals(failure.link()) || !target.project().equals(failure.project())))
        invalid("$.failure_context");
      var input = inputs.get(target.link());
      if (input == null || input.version() != target.version()) invalid("$.recovery_baselines");
      checkFields(input, target.connectors(), affected);
      if (!shared) candidate.set("schema", input.schema().deepCopy());
      var config =
          configs
              .addObject()
              .put("project_source_id", target.link().toString())
              .put("connector_revision", target.revision());
      config.set("navigation", failure.navigation().deepCopy());
      config.set("field_connectors", target.connectors().deepCopy());

      var baseline =
          baselines
              .addObject()
              .put("project_id", target.project().toString())
              .put("project_source_id", target.link().toString())
              .put("schema_version", input.version())
              .put("connector_revision", target.revision());
      baseline.set("schema", input.schema().deepCopy());
      baseline.set("field_connectors", target.connectors().deepCopy());
      baseline.set("latest_records", input.latest().deepCopy());
      baseline.putNull("approved_sample_ref");
      if (input.latest().isEmpty()) {
        if (target.sample() == null || target.sample().isNull()) missing = true;
        else {
          objectReference(target.sample(), "$.recovery_baselines.approved_sample_ref", false);
          baseline.set("approved_sample_ref", target.sample().deepCopy());
        }
      }
    }
    // 한 연결이라도 기준이 없으면 전체 공유 규칙을 자동 검증할 수 없다.
    return missing ? null : payload;
  }

  private static void checkFields(
      CollectionInputs.Input input, JsonNode connectors, JsonNode affected) {
    schema(input.schema(), "$.recovery_baselines.schema", false);
    latestRecords(input.latest(), input.schema(), "$.recovery_baselines.latest_records");
    fieldConnectors(connectors, "$.recovery_baselines.field_connectors");
    var ids = new HashSet<String>();
    for (var field : input.schema().get("fields"))
      if (!ids.add(field.get("field_id").stringValue())) invalid("$.recovery_baselines.schema");
    for (var field : affected)
      if (!ids.contains(field.stringValue())) invalid("$.failure_context.field_ids");
    for (var row : input.latest())
      if (row.get("field_values").size() != ids.size())
        invalid("$.recovery_baselines.latest_records");
    if (ids.isEmpty() || ids.size() != connectors.size())
      invalid("$.recovery_baselines.field_connectors");
    for (var connector : connectors)
      if (!ids.remove(connector.get("field_id").stringValue()))
        invalid("$.recovery_baselines.field_connectors");
  }

  private static JsonNode context(ObjectNode payload, RepairRequests.Failure failure) {
    var evidence = failure.evidence();
    boolean shared = failure.shared();
    String scope = shared ? "SOURCE" : "PROJECT_SOURCE";
    if (!scope.equals(evidence.path("scope").asString(""))
        || !RepairEvidence.supports(failure.code())
        || (shared && !"NAVIGATION_FAILED".equals(failure.code()))) invalid("$.failure_context");
    uuid(evidence.get("source_job_id"), "$.failure_context.source_job_id", false);
    var context =
        payload
            .putObject("failure_context")
            .put("source_job_id", evidence.get("source_job_id").stringValue())
            .put("source_id", failure.source().toString())
            .put("scope", scope);
    if (shared) context.putNull("project_id").putNull("project_source_id");
    else
      context
          .put("project_id", failure.project().toString())
          .put("project_source_id", failure.link().toString());
    var fields = array(evidence.get("field_ids"), "$.failure_context.field_ids");
    var ids = new HashSet<String>();
    for (var field : fields) {
      uuid(field, "$.failure_context.field_ids", false);
      if (shared || !ids.add(field.stringValue())) invalid("$.failure_context.field_ids");
    }
    context.set("field_ids", fields.deepCopy());
    var error =
        context
            .putObject("error")
            .put("code", failure.code())
            .put("message", shared ? "목록 이동에 실패했습니다." : "연결의 필드 수집에 실패했습니다.");
    if (evidence.hasNonNull("stage"))
      error.put("stage", text(evidence.get("stage"), "$.failure_context.error.stage"));
    error.putObject("details");
    return fields;
  }
}
