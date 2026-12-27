package com.weavo.analysis.job;

import com.weavo.analysis.job.infrastructure.messaging.ContractJson;
import com.weavo.analysis.job.infrastructure.messaging.Messages.AnalysisExecute;
import com.weavo.testing.FlowSuite;
import com.weavo.testing.Messages;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

class AnalysisFlowTest {
  @TestFactory
  List<DynamicTest> contractFlows() throws Exception {
    return FlowSuite.tests(
        "analysis",
        Map.of(
            "repair",
            com.weavo.analysis.approval.application.RecoveryAnalysisTest::recover,
            "analysis-heartbeat",
            com.weavo.worker.application.AnalysisDeliveryProbe::observe,
            "analysis-recommend",
            com.weavo.worker.application.AnalysisDeliveryProbe::observe,
            "analysis-storage-fail",
            com.weavo.worker.application.AnalysisDeliveryProbe::observe,
            "analysis-add-required",
            in -> com.weavo.analysis.approval.application.FinalAnalysisTest.missingRequired(),
            "analysisInput",
            input -> {
              var codec = new ContractJson();
              var request = Messages.example("analysis.execute");
              ((tools.jackson.databind.node.ObjectNode) request.path("payload"))
                  .put("purpose", input.path("purpose").stringValue());
              try {
                var command =
                    codec.commandPayload(
                        codec.readCommand(request.toString()), AnalysisExecute.class);
                return Map.of("accepted", true, "purpose", command.purpose());
              } catch (IllegalArgumentException invalid) {
                return Map.of("accepted", false);
              }
            },
            "workerMessage",
            input -> {
              var raw = Messages.example(input.path("message").stringValue());
              var event = new ContractJson().readEvent(raw.toString());
              var payload = event.payload();
              var attempt = payload.path("attempt_id").stringValue();
              var source = payload.path("source_results").get(0);
              var key =
                  "analysis/"
                      + payload.path("analysis_id").stringValue()
                      + "/revisions/"
                      + payload.path("revision").intValue()
                      + "/"
                      + source.path("project_source_id").stringValue()
                      + "/"
                      + event.jobId()
                      + "/"
                      + attempt
                      + "/sample.json";
              return Map.of("matches", key.equals(source.at("/sample_ref/key").stringValue()));
            }));
  }
}
