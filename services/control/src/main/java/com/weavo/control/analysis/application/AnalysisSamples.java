package com.weavo.control.analysis.application;

import com.weavo.control.analysis.infrastructure.AnalysisObjects;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.Set;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;

@Service
public class AnalysisSamples {
  public record Scope(
      String project, String analysis, String source, String job, String attempt, int revision) {
    String root() {
      return "analysis/" + analysis + "/";
    }

    String suffix() {
      return source + "/" + job + "/" + attempt + "/";
    }

    void check(JsonNode body, boolean versioned) {
      require(
          body.path("format_version").isIntegralNumber()
              && body.path("format_version").asLong(-1) == 1
              && analysis.equals(body.path("analysis_id").asString(""))
              && project.equals(body.path("project_id").asString(""))
              && source.equals(body.path("project_source_id").asString("")));
      if (versioned)
        require(
            body.path("revision").isIntegralNumber()
                && body.path("revision").asLong(-1) == revision);
      if (body.has("attempt_id")) require(attempt.equals(body.get("attempt_id").asString("")));
      if (body.has("job_id")) require(job.equals(body.get("job_id").asString("")));
    }
  }

  private final AnalysisObjects objects;
  private final ObjectMapper json;

  public AnalysisSamples(AnalysisObjects objects, ObjectMapper json) {
    this.objects = objects;
    this.json = json;
  }

  static void require(boolean condition) {
    if (!condition) throw new IllegalArgumentException("Inconsistent analysis result");
  }

  public JsonNode intermediate(Scope scope, JsonNode ref, String url) {
    var body = objects.read(ref, scope.root() + "intermediate/" + scope.suffix() + "result.json");
    scope.check(body, false);
    require(
        scope.job.equals(body.path("job_id").asString(""))
            && url.equals(body.path("list_url").asString(""))
            && body.path("fields").isArray());
    return body;
  }

  public ArrayNode read(Scope scope, JsonNode ref, Set<String> fieldIds, boolean passed) {
    var rows = json.createArrayNode();
    if (ref.isNull()) {
      require(!passed);
      return rows;
    }
    var body =
        objects.read(
            ref,
            scope.root() + "revisions/" + scope.revision + "/" + scope.suffix() + "sample.json");
    scope.check(body, true);
    var samples = body.path("samples");
    require(samples.isArray() && (!passed || !samples.isEmpty()));
    var indices = new HashSet<Integer>();
    for (var sample : samples) {
      int index = sample.path("sample_index").asInt(-1);
      require(
          sample.path("sample_index").isIntegralNumber()
              && sample.path("sample_index").asLong(-1) == index
              && index >= 0
              && indices.add(index)
              && sample.has("source_url")
              && (sample.get("source_url").isNull() || sample.get("source_url").isTextual())
              && sample.path("fields").isArray());
      var row = rows.addObject().put("sample_index", index);
      row.set("source_url", sample.get("source_url"));
      var fields = row.putArray("fields");
      var seen = new HashSet<String>();
      for (var field : sample.get("fields")) {
        String id = field.path("field_id").asString("");
        com.weavo.worker.infrastructure.messaging.MessageValidation.uuid(
            field.get("field_id"), "field_id", false);
        require(seen.add(id) && (fieldIds.isEmpty() || fieldIds.contains(id)));
        String status = field.path("status").asString("");
        require(
            Set.of("SUCCESS", "ABSENT", "FAILED").contains(status)
                && (!passed || !status.equals("FAILED")));
        var raw = field.path("raw_values");
        require(raw.isArray());
        for (var v : raw) require(v.isTextual());
        var value = field.path("value");
        require(value.isNull() || value.isTextual() || value.isNumber() || value.isBoolean());
        var matches = field.path("match_count");
        require(matches.isNull() || (matches.isIntegralNumber() && matches.longValue() >= 0));
        if (!status.equals("SUCCESS")) require(value.isNull() && raw.isEmpty());
        require(
            field.has("error")
                && (status.equals("FAILED")
                    ? field.get("error").isObject()
                    : field.get("error").isNull()));
        var view = fields.addObject().put("field_id", id).put("status", status);
        view.set("match_count", matches);
        view.set("value", value);
        view.set("raw_values", raw);
        view.set("error", error(field.get("error")));
        view.putNull("failure_expires_at");
        var sidecar = field.path("failure_raw_ref");
        if (sidecar.isObject()) {
          require(status.equals("FAILED"));
          Instant expires = Instant.parse(field.path("failure_expires_at").asString(""));
          String key =
              scope.root()
                  + "failures/"
                  + scope.suffix()
                  + "sample-"
                  + index
                  + "/field-"
                  + id
                  + ".json";
          require(
              key.equals(sidecar.path("key").asString(""))
                  && ref.path("bucket").equals(sidecar.path("bucket")));
          view.put("failure_expires_at", expires.toString());
          if (Instant.now().isBefore(expires)) {
            var failure = objects.read(sidecar, key);
            scope.check(failure, true);
            require(
                failure.path("sample_index").isIntegralNumber()
                    && failure.path("sample_index").asLong(-1) == index
                    && id.equals(failure.path("field_id").asString(""))
                    && Instant.parse(failure.path("observed_at").asString(""))
                        .plus(7, ChronoUnit.DAYS)
                        .equals(expires));
            var values = failure.path("raw_values");
            require(values.isArray());
            for (var v : values) require(v.isTextual());
            view.set("raw_values", values);
          }
        } else require(sidecar.isNull() && field.path("failure_expires_at").isNull());
      }
      if (passed) require(seen.equals(fieldIds));
    }
    return rows;
  }

  public JsonNode error(JsonNode original) {
    if (original == null || original.isNull()) return json.nullNode();
    var safe = json.createObjectNode();
    safe.set("code", original.path("code"));
    safe.put("message", "출처 분석 또는 필드 검증에 실패했습니다.");
    if (original.path("stage").isTextual()) safe.set("stage", original.get("stage"));
    safe.putObject("details");
    return safe;
  }
}
