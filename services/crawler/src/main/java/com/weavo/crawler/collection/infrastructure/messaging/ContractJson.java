package com.weavo.crawler.collection.infrastructure.messaging;

import com.weavo.worker.infrastructure.messaging.WorkerMessageJson;
import java.util.Map;

/** JSON contract for Crawler commands and events. */
public final class ContractJson extends WorkerMessageJson<Messages.CollectionExecute> {
  public ContractJson() {
    super(
        "collection.execute",
        Messages.CollectionExecute.class,
        Map.of(
            "collection.completed", Messages.CollectionCompleted.class,
            "job.issue.detected", Messages.JobIssueDetected.class),
        ContractValidator::validateCommand,
        ContractValidator::validateEvent,
        command -> {});
  }
}
