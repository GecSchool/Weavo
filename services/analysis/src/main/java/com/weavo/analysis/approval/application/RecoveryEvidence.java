package com.weavo.analysis.approval.application;

import com.weavo.analysis.job.infrastructure.messaging.Messages.RecoveryBaseline;
import com.weavo.analysis.job.infrastructure.messaging.Messages.Schema;
import com.weavo.analysis.joint.application.AnalysisArtifacts;
import com.weavo.analysis.source.application.SourceValidation;
import com.weavo.extraction.FieldValueConverter;
import com.weavo.extraction.FieldValueConverter.Type;
import com.weavo.worker.application.AttemptContext;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;

/** Reads comparable historical values and requires a distinct observation for each baseline row. */
final class RecoveryEvidence {
  private static final String UUID = "[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}";
  private static final Pattern SAMPLE_PATH =
      Pattern.compile(
          "^analysis/("
              + UUID
              + ")/revisions/([1-9][0-9]*)/("
              + UUID
              + ")/"
              + UUID
              + "/"
              + UUID
              + "/sample\\.json$");
  private static final Set<String> VALID_SAMPLE_FIELDS = Set.of("SUCCESS", "ABSENT");

  private final AnalysisArtifacts artifacts;

  RecoveryEvidence(AnalysisArtifacts artifacts) {
    this.artifacts = artifacts;
  }

  List<Map<String, Object>> baseline(RecoveryBaseline baseline, AttemptContext attempt)
      throws InterruptedException {
    if (!baseline.latestRecords().isEmpty()) {
      return baseline.latestRecords().stream()
          .map(record -> canonical(record.fieldValues(), baseline.schema()))
          .toList();
    }
    var ref = baseline.approvedSampleRef();
    if (ref == null) {
      throw new Invalid("BASELINE_MISSING");
    }
    var key = SAMPLE_PATH.matcher(ref.key());
    if (!key.matches() || !baseline.projectSourceId().equals(key.group(3))) {
      throw new Invalid("SAMPLE_OWNER_MISMATCH");
    }
    JsonNode body = artifacts.get(ref, JsonNode.class, attempt);
    if (body == null
        || body.path("format_version").asInt() != 1
        || !key.group(1).equals(body.path("analysis_id").asText())
        || !key.group(2).equals(body.path("revision").asText())
        || !baseline.projectId().equals(body.path("project_id").asText())
        || !baseline.projectSourceId().equals(body.path("project_source_id").asText())) {
      throw new Invalid("SAMPLE_OWNER_MISMATCH");
    }
    var samples = body.path("samples");
    if (!samples.isArray() || samples.isEmpty()) {
      throw new Invalid("BASELINE_MISSING");
    }
    var records = new ArrayList<Map<String, Object>>();
    for (var sample : samples) {
      var fields = sample.path("fields");
      if (!fields.isArray()) {
        throw new Invalid("INCOMPLETE_APPROVED_SAMPLE");
      }
      Map<String, Object> row = new LinkedHashMap<>();
      for (var field : fields) {
        String id = field.path("field_id").asText();
        var node = field.path("value");
        if (row.containsKey(id)
            || !VALID_SAMPLE_FIELDS.contains(field.path("status").asText())
            || node.isMissingNode()
            || (field.path("status").asText().equals("ABSENT") && !node.isNull())) {
          throw new Invalid("INCOMPLETE_APPROVED_SAMPLE");
        }
        row.put(id, scalar(node));
      }
      records.add(canonical(row, baseline.schema()));
    }
    return List.copyOf(records);
  }

  private static Object scalar(JsonNode value) {
    if (value.isNull()) {
      return null;
    }
    if (value.isTextual()) {
      return value.asText();
    }
    if (value.isBoolean()) {
      return value.asBoolean();
    }
    if (value.isNumber()) {
      return value.decimalValue();
    }
    throw new Invalid("INCOMPLETE_APPROVED_SAMPLE");
  }

  static boolean matches(
      List<Map<String, Object>> baseline, Schema schema, List<SourceValidation.Sample> observed) {
    var unmatched = new ArrayList<>(baseline);
    for (var sample : observed) {
      observe(unmatched, schema, sample);
    }
    return !baseline.isEmpty() && unmatched.isEmpty();
  }

  static java.util.function.Function<SourceValidation.Sample, SourceValidation.RecoveryMatch>
      comparison(List<Map<String, Object>> baseline, Schema schema) {
    var remaining = new ArrayList<>(baseline);
    return sample -> {
      if (!observe(remaining, schema, sample)) {
        return SourceValidation.RecoveryMatch.UNMATCHED;
      }
      return remaining.isEmpty()
          ? SourceValidation.RecoveryMatch.COMPLETE
          : SourceValidation.RecoveryMatch.MATCHED;
    };
  }

  private static boolean observe(
      List<Map<String, Object>> remaining, Schema schema, SourceValidation.Sample sample) {
    if (!sample.complete()) {
      return false;
    }
    Map<String, Object> row = new LinkedHashMap<>();
    for (var field : sample.fields()) {
      if (row.containsKey(field.fieldId()) || field.result().failure() != null) {
        throw new Invalid("INVALID_OBSERVED_ROW");
      }
      row.put(field.fieldId(), field.result().value());
    }
    return remaining.remove(canonical(row, schema));
  }

  private static Map<String, Object> canonical(Map<String, Object> row, Schema schema) {
    var ids = schema.fields().stream().map(field -> field.fieldId()).collect(Collectors.toSet());
    if (!ids.equals(row.keySet())) {
      throw new Invalid("BASELINE_FIELD_SET_MISMATCH");
    }
    var canonical = new LinkedHashMap<String, Object>();
    for (var field : schema.fields()) {
      var value = row.get(field.fieldId());
      var type = Type.valueOf(field.type().toUpperCase(Locale.ROOT));
      if (value != null
          && !switch (type) {
            case NUMBER -> value instanceof Number;
            case BOOLEAN -> value instanceof Boolean;
            default -> value instanceof String;
          }) {
        throw new Invalid("BASELINE_FIELD_TYPE_MISMATCH");
      }
      var converted =
          FieldValueConverter.convert(Objects.toString(value, null), type, field.nullable());
      if (converted.failure() != null) {
        throw new Invalid("BASELINE_FIELD_TYPE_MISMATCH");
      }
      Object result = converted.value();
      canonical.put(
          field.fieldId(),
          result instanceof BigDecimal number ? number.stripTrailingZeros() : result);
    }
    return canonical;
  }

  static final class Invalid extends IllegalArgumentException {
    Invalid(String reason) {
      super(reason);
    }
  }
}
