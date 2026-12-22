package com.weavo.ingestion.job;

import com.weavo.ingestion.dataset.DatasetService;
import org.springframework.stereotype.Service;

/** 작업 종류를 담당 서비스로 넘긴다. 예외가 나면 수신을 확정하지 않는다. */
@Service
public class CommandHandler {
  private final DatasetService datasets;

  public CommandHandler(DatasetService datasets) {
    this.datasets = datasets;
  }

  public void handle(String body) {
    var command = Command.read(body);
    switch (command.type()) {
      case "dataset.apply" -> datasets.apply(command);
      default -> throw new UnsupportedOperationException("Not implemented: " + command.type());
    }
  }
}
