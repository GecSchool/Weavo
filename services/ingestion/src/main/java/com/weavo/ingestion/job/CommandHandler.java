package com.weavo.ingestion.job;

import com.weavo.ingestion.collection.application.IngestionService;
import com.weavo.ingestion.dataset.DatasetService;
import com.weavo.ingestion.dataset.ProjectDeletionService;
import com.weavo.ingestion.schema.SchemaService;
import org.springframework.stereotype.Service;

/** 작업 종류를 담당 서비스로 넘긴다. 예외가 나면 수신을 확정하지 않는다. */
@Service
public class CommandHandler {
  private final DatasetService datasets;
  private final SchemaService schemas;
  private final IngestionService ingestion;
  private final ProjectDeletionService deletions;

  public CommandHandler(
      DatasetService datasets,
      SchemaService schemas,
      IngestionService ingestion,
      ProjectDeletionService deletions) {
    this.deletions = deletions;
    this.ingestion = ingestion;
    this.schemas = schemas;
    this.datasets = datasets;
  }

  public void handle(String body) {
    var command = Command.read(body);
    switch (command.type()) {
      case "dataset.apply" -> datasets.apply(command);
      case "schema.prepare" -> schemas.prepare(command);
      case "ingestion.execute" -> ingestion.ingest(command);
      case "project-data.delete" -> deletions.delete(command);
      default -> throw new UnsupportedOperationException("Not implemented: " + command.type());
    }
  }
}
