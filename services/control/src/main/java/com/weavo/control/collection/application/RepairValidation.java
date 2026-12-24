package com.weavo.control.collection.application;

import com.weavo.control.analysis.application.AnalysisSamples;
import com.weavo.siteaccess.rule.FieldConnector;
import com.weavo.siteaccess.rule.Navigation;
import java.time.DateTimeException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 분석 결과와 승인한 범위, 시도별 샘플을 대조한다. 규칙을 활성화하지 않는다. */
@Service
public class RepairValidation {
  record Verdict(String status, Set<UUID> reviews) {}

  private static final Verdict UNVERIFIED = new Verdict("NEEDS_REVIEW", Set.of());
  private final ObjectMapper json;
  private final AnalysisSamples samples;
  private final String bucket;

  public RepairValidation(
      ObjectMapper json,
      AnalysisSamples samples,
      @Value("${weavo.aws.bucket:${WEAVO_S3_BUCKET:weavo-local-artifacts}}") String bucket) {
    this.json = json;
    this.samples = samples;
    this.bucket = bucket;
  }

  Verdict inspect(UUID job, JsonNode request, JsonNode result) {
    try {
      boolean shared = "REPAIR_NAVIGATION".equals(request.path("purpose").asString(""));
      boolean change = result.get("schema_change_required").booleanValue();
      var baselines = index(request.get("recovery_baselines"), "project_source_id");
      var rows = index(result.get("source_results"), "project_source_id");
      require(!baselines.isEmpty() && baselines.keySet().equals(rows.keySet()));
      if (shared && change) return projectReview(job, result, baselines, rows);
      if (!"SUCCEEDED".equals(result.path("status").asString("")) || !result.path("error").isNull())
        return UNVERIFIED;
      var candidate = result.path("candidate");
      var original = request.get("current_candidate");
      require(candidate.path("candidate_mappings").equals(original.path("candidate_mappings")));
      require(
          candidate
              .path("excluded_project_source_ids")
              .equals(original.path("excluded_project_source_ids")));
      var previous = index(original.path("source_configs"), "project_source_id");
      var configs = index(candidate.path("source_configs"), "project_source_id");
      require(
          previous.keySet().equals(baselines.keySet())
              && configs.keySet().equals(baselines.keySet()));
      if (shared) require(candidate.path("schema").isNull() && request.path("project_id").isNull());
      else
        require(
            configs.size() == 1 && "REPAIR_CONNECTOR".equals(request.path("purpose").asString("")));
      var affected = new HashSet<String>();
      for (var field : request.path("failure_context").path("field_ids"))
        affected.add(field.stringValue());

      Navigation common = null;
      for (var entry : baselines.entrySet()) {
        String link = entry.getKey();
        var base = entry.getValue();
        var config = configs.get(link);
        var row = rows.get(link);
        require(
            "SUCCEEDED".equals(row.path("status").asString(""))
                && "PASSED".equals(row.path("validation_status").asString(""))
                && row.path("error").isNull()
                && row.path("intermediate_ref").isNull());
        require(config.path("connector_revision").equals(base.get("connector_revision")));
        var before = json.treeToValue(previous.get(link).get("navigation"), Navigation.class);
        var after = json.treeToValue(config.get("navigation"), Navigation.class);
        require(
            Navigation.normalizedListUrl(before.listUrl())
                .equals(Navigation.normalizedListUrl(after.listUrl())));
        if (common == null) common = after;
        else require(common.hasSameSourceAs(after));
        if (!shared) {
          require(
              before.hasSameSourceAs(after)
                  && request.path("project_id").equals(base.get("project_id")));
          require(
              request
                  .path("failure_context")
                  .path("project_source_id")
                  .equals(base.get("project_source_id")));
        }
        var schema = shared ? base.get("schema") : candidate.path("schema");
        var fields = verifyRules(base, config, schema, shared, affected, change);
        var observed = read(job, result, base, row, fields.keySet(), true);
        require(!observed.isEmpty());
        for (var sample : observed)
          for (var field : sample.get("fields"))
            verifyValue(fields.get(field.get("field_id").stringValue()), field.get("value"));
      }
      if (change)
        return new Verdict(
            "APPROVAL_REQUIRED", Set.of(UUID.fromString(configs.keySet().iterator().next())));
      return new Verdict("VERIFIED", Set.of());
    } catch (IllegalArgumentException | DateTimeException | JacksonException invalid) {
      // S3 전송 오류는 호출자에게 전달하여 동일한 결과를 다시 처리한다.
      return UNVERIFIED;
    }
  }

  private Map<String, JsonNode> verifyRules(
      JsonNode base,
      JsonNode config,
      JsonNode schema,
      boolean shared,
      Set<String> affected,
      boolean change) {
    var fields = index(schema.path("fields"), "field_id");
    var approved = index(base.path("schema").path("fields"), "field_id");
    var connectors = index(config.get("field_connectors"), "field_id");
    var original = index(base.get("field_connectors"), "field_id");
    var ids = approved.keySet();
    require(
        !ids.isEmpty()
            && ids.equals(fields.keySet())
            && ids.equals(connectors.keySet())
            && ids.equals(original.keySet())
            && ids.containsAll(affected));
    boolean changed = false;
    for (var id : ids) {
      boolean editable = !shared && (affected.isEmpty() || affected.contains(id));
      var connector = json.treeToValue(connectors.get(id), FieldConnector.class);
      if (!editable)
        require(connector.equals(json.treeToValue(original.get(id), FieldConnector.class)));
      var field = fields.get(id);
      var old = approved.get(id);
      for (var key :
          Set.of(
              "api_name", "display_name", "description", "display_order", "recommendation_reason"))
        require(field.path(key).asString("").equals(old.path(key).asString("")));
      if (!field.get("type").equals(old.get("type"))
          || !field.get("nullable").equals(old.get("nullable"))) {
        require(editable);
        changed = true;
      }
    }
    require(change == changed);
    return fields;
  }

  // 공유 복구가 실패하면 실제 타입 검증 실패가 확인된 프로젝트만 별도 분석 대상이다.
  private Verdict projectReview(
      UUID job, JsonNode result, Map<String, JsonNode> baselines, Map<String, JsonNode> rows) {
    require(
        "FAILED".equals(result.path("status").asString(""))
            && result.path("candidate").isNull()
            && result.path("error").isObject());
    var reviews = new HashSet<UUID>();
    for (var entry : rows.entrySet()) {
      var row = entry.getValue();
      var error = row.path("error");
      var details = error.path("details");
      if (!"PROJECT_SCHEMA_REVIEW_REQUIRED".equals(details.path("reason").asString(""))) continue;
      var base = baselines.get(entry.getKey());
      require(
          "FAILED".equals(row.path("status").asString(""))
              && "FAILED".equals(row.path("validation_status").asString(""))
              && row.path("intermediate_ref").isNull()
              && conversion(error)
              && base.get("project_id").equals(details.path("project_id"))
              && !details.path("observed_reason").asString("").isBlank());
      String fieldId = details.path("field_id").asString("");
      var ids = index(base.get("schema").get("fields"), "field_id").keySet();
      require(ids.contains(fieldId));
      var observed = read(job, result, base, row, ids, false);
      boolean confirmed = false;
      for (var sample : observed)
        for (var field : sample.get("fields"))
          if (fieldId.equals(field.path("field_id").asString(""))
              && "FAILED".equals(field.path("status").asString(""))
              && conversion(field.path("error"))) confirmed = true;
      require(confirmed);
      reviews.add(UUID.fromString(entry.getKey()));
    }
    return reviews.isEmpty() ? UNVERIFIED : new Verdict("PROJECT_REVIEW", Set.copyOf(reviews));
  }

  private static boolean conversion(JsonNode error) {
    return "TYPE_CONVERSION_FAILED".equals(error.path("code").asString(""))
        && "TYPE_CONVERSION".equals(error.path("stage").asString(""));
  }

  private JsonNode read(
      UUID job, JsonNode result, JsonNode base, JsonNode row, Set<String> ids, boolean passed) {
    var scope =
        new AnalysisSamples.Scope(
            base.get("project_id").stringValue(), result.get("analysis_id").stringValue(),
            base.get("project_source_id").stringValue(), job.toString(),
            result.get("attempt_id").stringValue(), result.get("revision").intValue());
    var ref = row.path("sample_ref");
    String key =
        "analysis/"
            + scope.analysis()
            + "/revisions/"
            + scope.revision()
            + "/"
            + scope.source()
            + "/"
            + scope.job()
            + "/"
            + scope.attempt()
            + "/sample.json";
    require(
        bucket.equals(ref.path("bucket").asString("")) && key.equals(ref.path("key").asString("")));
    return samples.read(scope, ref, ids, passed);
  }

  private static void verifyValue(JsonNode field, JsonNode value) {
    if (value.isNull()) require(field.get("nullable").booleanValue());
    else
      require(
          switch (field.get("type").stringValue()) {
            case "number" -> value.isNumber();
            case "boolean" -> value.isBoolean();
            default -> value.isTextual();
          });
  }

  private static Map<String, JsonNode> index(JsonNode rows, String key) {
    require(rows != null && rows.isArray());
    var indexed = new HashMap<String, JsonNode>();
    for (var row : rows) require(indexed.put(row.get(key).stringValue(), row) == null);
    return indexed;
  }

  private static void require(boolean valid) {
    if (!valid) throw new IllegalArgumentException("Inconsistent repair evidence");
  }
}
