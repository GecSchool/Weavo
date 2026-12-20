package com.weavo.ingestion.collection.application;

import com.weavo.extraction.FieldValueProcessor;
import com.weavo.ingestion.collection.application.RecordExtractor.Extraction;
import com.weavo.ingestion.collection.domain.IngestRequest;
import com.weavo.ingestion.collection.domain.WriteMode;
import com.weavo.ingestion.collection.infrastructure.RecordWriter;
import com.weavo.ingestion.job.Command;
import com.weavo.ingestion.job.ReceiptService;
import com.weavo.ingestion.job.ReceiptService.Outcome;
import com.weavo.ingestion.job.ReceiptService.Project;
import com.weavo.ingestion.job.ReceiptService.Source;
import com.weavo.ingestion.job.Rejected;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 채택된 스냅숏을 추출한 뒤, 짧은 트랜잭션에서 가드를 다시 확인하고 저장한다. */
@Service
public class IngestionService {
  private final ReceiptService receipts;
  private final RecordWriter writer;
  private final RecordExtractor extractor;

  public IngestionService(
      ReceiptService receipts,
      RecordWriter writer,
      ArtifactStore store,
      FieldValueProcessor.Parser parser) {
    this.receipts = receipts;
    this.writer = writer;
    this.extractor = new RecordExtractor(store, parser);
  }

  public void ingest(Command command) {
    var request = IngestRequest.read(command.payload());
    if (receipts.settled(command)) return;
    // 이미 막힌 작업이면 화면을 읽거나 실패 원문을 남기지 않는다.
    var extraction =
        permitted(receipts.find(request.project()), request)
            ? extractor.extract(command, request)
            : null;
    receipts.finish(command, project -> store(project, command.jobId(), request, extraction));
  }

  private boolean permitted(Project project, IngestRequest request) {
    try {
      writer.authorize(project, request);
      return true;
    } catch (Rejected rejected) {
      return false;
    }
  }

  private Outcome store(Project project, UUID job, IngestRequest request, Extraction extraction) {
    var result = describe(request);
    boolean permitted = Rejected.capture(result, () -> writer.authorize(project, request));
    Integer normal = extraction == null ? null : extraction.normalCount();
    result.put("normal_extracted_record_count", normal);
    List<ObjectNode> issues = List.of();
    if (permitted) {
      if (extraction == null) {
        throw new IllegalStateException("Write became permitted after the check");
      }
      issues = extraction.issues();
      if (extraction.error() != null) {
        result.put("status", "FAILED").set("error", extraction.error());
      } else {
        var written = writer.write(project, job, request, extraction.rows());
        result.put("dataset_revision", written.datasetRevision());
        result.put("invalid_record_count", extraction.invalidCount());
        if (request.mode() != WriteMode.PREPARE) {
          result.put("inserted_record_count", written.inserted());
          result.put("duplicate_record_count", normal - written.inserted());
        }
      }
    }
    return new Outcome(
        request.mode().name(),
        request.change(),
        request.schemaVersion(),
        "SUCCEEDED".equals(result.get("status").stringValue()),
        "ingestion.completed",
        result,
        new Source(request.projectSource(), request.connectorRevision(), normal),
        issues);
  }

  private static ObjectNode describe(IngestRequest request) {
    return JsonMapper.shared()
        .createObjectNode()
        .put("project_id", request.project().toString())
        .put("project_source_id", request.projectSource().toString())
        .put("source_id", request.source().toString())
        .put("mode", request.mode().name())
        .put("schema_version", request.schemaVersion())
        .put("connector_revision", request.connectorRevision())
        .put("change_job_id", request.change() == null ? null : request.change().toString())
        .putNull("dataset_revision");
  }
}
