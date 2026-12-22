package com.weavo.ingestion.collection.application;

import com.weavo.extraction.FieldExtractor;
import com.weavo.extraction.FieldValueProcessor;
import com.weavo.extraction.FieldValueProcessor.ParserUnavailable;
import com.weavo.extraction.FieldValueProcessor.Stage;
import com.weavo.extraction.HtmlScope;
import com.weavo.ingestion.collection.application.SnapshotReader.InvalidSnapshot;
import com.weavo.ingestion.collection.application.SnapshotReader.Item;
import com.weavo.ingestion.collection.application.SnapshotReader.Page;
import com.weavo.ingestion.collection.domain.IngestRequest;
import com.weavo.ingestion.collection.domain.IngestRequest.Field;
import com.weavo.ingestion.collection.infrastructure.RecordWriter.Row;
import com.weavo.ingestion.job.Command;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 저장 전에 스냅숏에서 값을 뽑고 검증한다. DB 잠금을 잡지 않은 상태에서 실행한다. */
final class RecordExtractor {
  // 같은 규칙의 실패가 행마다 반복돼도 결과 메시지가 SQS 한도를 넘지 않게 한다.
  private static final int EVIDENCE_PER_FIELD = 3;

  /** error가 있으면 한 행도 저장하지 않는다. normalCount가 null이면 건수를 확정하지 못했다. */
  record Extraction(
      List<Row> rows,
      Integer normalCount,
      int invalidCount,
      ObjectNode error,
      List<ObjectNode> issues) {}

  private final ArtifactStore store;
  private final SnapshotReader snapshots;
  private final FieldValueProcessor processor;

  RecordExtractor(ArtifactStore store, FieldValueProcessor.Parser parser) {
    this.store = store;
    this.snapshots = new SnapshotReader(store);
    this.processor = new FieldValueProcessor(parser);
  }

  Extraction extract(Command command, IngestRequest request) {
    try {
      var run = new Run(command, request);
      for (var item : snapshots.read(command.parentJobId(), request)) run.add(item);
      return run.complete();
    } catch (InvalidSnapshot failure) {
      return undetermined(error("SNAPSHOT_READ_FAILED", "SNAPSHOT_READ", "수집 스냅샷을 읽지 못했습니다."));
    } catch (ParserUnavailable failure) {
      return undetermined(error("TECHNICAL_FAILURE", "PARSER_CALL", "격리 파서의 응답을 확인하지 못했습니다."));
    }
  }

  private static Extraction undetermined(ObjectNode error) {
    return new Extraction(List.of(), null, 0, error, List.of());
  }

  private static ObjectNode error(String code, String stage, String message) {
    var error =
        JsonMapper.shared()
            .createObjectNode()
            .put("code", code)
            .put("stage", stage)
            .put("message", message);
    error.putObject("details");
    return error;
  }

  private record Failure(UUID field, String reason, List<String> raw) {}

  private final class Run {
    private final Command command;
    private final IngestRequest request;
    private final UUID attempt = UUID.randomUUID();
    private final List<Row> rows = new ArrayList<>();
    private final Map<String, List<Failure>> failures = new LinkedHashMap<>();
    private int invalid;
    private int nullSkipped;
    private int evidenceIndex;

    Run(Command command, IngestRequest request) {
      this.command = command;
      this.request = request;
    }

    void add(Item item) {
      if (item.failed()) {
        // 최초·추가·리비전에는 일부가 빠진 결과를 적용하지 않는다.
        if (!request.recurring())
          fail("FIELD_EXTRACTION_FAILED", null, "CRAWLER_FAILED", List.of());
        invalid++;
        return;
      }
      var values = JsonMapper.shared().createObjectNode();
      var opened = new HashMap<Page, HtmlScope>();
      boolean valid = true;
      boolean missing = false;
      for (var field : request.fields()) {
        var extraction = extraction(item, field, opened);
        var result =
            processor.process(extraction, field.parserCode(), field.type(), field.nullable());
        if (result.failure() == null) {
          put(values, field.id().toString(), result.value());
        } else if (request.recurring()
            && extraction.status() == FieldExtractor.Status.SUCCESS
            && "NULL_NOT_ALLOWED".equals(result.failure().reason())) {
          // 다른 필드의 규칙 실패를 가리지 않도록 나머지도 계속 검사한다.
          missing = true;
        } else {
          valid = false;
          fail(
              code(result.failure().stage()),
              field.id(),
              result.failure().reason(),
              extraction.rawValues());
        }
      }
      if (!valid) invalid++;
      else if (missing) nullSkipped++;
      else rows.add(new Row(values, item.sourceUrl(), item.capturedAt()));
    }

    private FieldExtractor.Result extraction(Item item, Field field, Map<Page, HtmlScope> opened) {
      HtmlScope scope = null;
      switch (field.location()) {
        case ABSENT -> {
          return FieldExtractor.absent();
        }
        case LIST -> scope = item.scope();
        case DETAIL -> {
          var page = item.details().get(field.id());
          if (page != null) scope = opened.computeIfAbsent(page, snapshots::open);
        }
      }
      return field.attribute() == null
          ? FieldExtractor.extractText(scope, field.selector())
          : FieldExtractor.extractAttribute(scope, field.selector(), field.attribute());
    }

    private void fail(String code, UUID field, String reason, List<String> raw) {
      failures
          .computeIfAbsent(code, ignored -> new ArrayList<>())
          .add(new Failure(field, reason, raw));
    }

    Extraction complete() {
      var issues = new ArrayList<ObjectNode>();
      failures.forEach((code, found) -> issues.add(fieldIssue(code, found)));
      if (rows.isEmpty() && issues.isEmpty()) issues.add(issue(empty(), List.of()));
      boolean rejected = rows.isEmpty() || (!request.recurring() && !failures.isEmpty());
      return new Extraction(
          List.copyOf(rows),
          rows.size(),
          invalid + nullSkipped,
          rejected ? (ObjectNode) issues.getFirst().get("error").deepCopy() : null,
          issues);
    }

    private ObjectNode empty() {
      var error =
          error(
              "EMPTY_EXTRACTION",
              "FIELD_VALIDATION",
              nullSkipped > 0 ? "필수 필드가 null인 항목을 제외한 뒤 정상 추출 건수가 0건입니다." : "정상 추출 건수가 0건입니다.");
      var details =
          ((ObjectNode) error.get("details"))
              .put("normal_extracted_record_count", 0)
              .put("null_skipped_record_count", nullSkipped);
      if (nullSkipped > 0) details.put("reason", "NULL_NOT_ALLOWED");
      return error.put("retryable", false);
    }

    private ObjectNode fieldIssue(String code, List<Failure> found) {
      var error = error(code, "FINAL_EXTRACTION", "필드 추출 결과를 검증하지 못했습니다.");
      ((ObjectNode) error.get("details"))
          .put("reason", found.getFirst().reason())
          .put("failed_value_count", found.size());
      var stored = new HashMap<UUID, Integer>();
      var fields = new TreeSet<UUID>();
      var evidence = JsonMapper.shared().createArrayNode();
      for (var failure : found) {
        if (failure.field() == null) continue;
        fields.add(failure.field());
        if (failure.raw().isEmpty()
            || stored.getOrDefault(failure.field(), 0) >= EVIDENCE_PER_FIELD) continue;
        stored.merge(failure.field(), 1, Integer::sum);
        evidence.add(evidence(failure));
      }
      if (!evidence.isEmpty()) error.set("failure_evidence", evidence);
      return issue(error, List.copyOf(fields));
    }

    /** 원문은 메시지나 로그 대신 7일 뒤 만료되는 별도 객체에만 둔다. */
    private ObjectNode evidence(Failure failure) {
      var observedAt = Instant.now();
      int index = evidenceIndex++;
      String key =
          "failures/INGESTION/%s/%s/%s/%s/%d.json"
              .formatted(command.jobId(), attempt, request.projectSource(), failure.field(), index);
      var body =
          JsonMapper.shared()
              .createObjectNode()
              .put("format_version", 1)
              .put("reporting_service", "INGESTION")
              .put("job_id", command.jobId().toString())
              .put("attempt_id", attempt.toString())
              .put("project_id", request.project().toString())
              .put("project_source_id", request.projectSource().toString())
              .put("field_id", failure.field().toString())
              .put("failure_index", index)
              .put("observed_at", observedAt.toString());
      var raw = body.putArray("raw_values");
      failure.raw().forEach(raw::add);
      store.writeJson(key, body.toString());

      var evidence =
          JsonMapper.shared()
              .createObjectNode()
              .put("project_source_id", request.projectSource().toString())
              .put("field_id", failure.field().toString());
      evidence.putObject("ref").put("bucket", store.bucket()).put("key", key);
      return evidence.put("expires_at", observedAt.plus(Duration.ofDays(7)).toString());
    }

    private ObjectNode issue(ObjectNode error, List<UUID> fields) {
      var issue =
          JsonMapper.shared()
              .createObjectNode()
              .put("reporting_service", "INGESTION")
              .put("scope", "PROJECT_SOURCE")
              .put("source_id", request.source().toString())
              .put("project_id", request.project().toString())
              .put("project_source_id", request.projectSource().toString());
      var ids = issue.putArray("field_ids");
      fields.forEach(id -> ids.add(id.toString()));
      issue
          .put("schema_version", request.schemaVersion())
          .put("connector_revision", request.connectorRevision());
      issue.set("error", error);
      return issue;
    }
  }

  private static String code(Stage stage) {
    return switch (stage) {
      case EXTRACTION -> "FIELD_EXTRACTION_FAILED";
      case PARSER, PARSER_INPUT -> "PARSER_FAILED";
      case TYPE_CONVERSION -> "TYPE_CONVERSION_FAILED";
    };
  }

  private static void put(ObjectNode values, String field, Object value) {
    switch (value) {
      case null -> values.putNull(field);
      case BigDecimal number -> values.put(field, number);
      case Boolean flag -> values.put(field, flag);
      default -> values.put(field, (String) value);
    }
  }
}
