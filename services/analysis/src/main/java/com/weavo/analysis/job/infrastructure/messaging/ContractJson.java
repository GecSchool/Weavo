package com.weavo.analysis.job.infrastructure.messaging;

import com.weavo.worker.infrastructure.messaging.WorkerMessageJson;
import java.util.Map;

/** JSON contract for Analysis commands and events. */
public final class ContractJson extends WorkerMessageJson<Messages.AnalysisExecute> {
  public ContractJson() {
    super(
        "analysis.execute",
        Messages.AnalysisExecute.class,
        Map.of("analysis.completed", Messages.AnalysisCompleted.class),
        ContractValidator::validateCommand,
        ContractValidator::validateEvent,
        ContractValidator::validateRepairTargets);
  }
}
