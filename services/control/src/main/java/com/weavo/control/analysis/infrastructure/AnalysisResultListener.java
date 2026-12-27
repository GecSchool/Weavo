package com.weavo.control.analysis.infrastructure;

import com.weavo.control.analysis.application.CandidateEditResults;
import com.weavo.control.analysis.application.InitialAnalysisResults;
import com.weavo.control.collection.application.AppendResults;
import com.weavo.control.collection.application.CollectionResults;
import com.weavo.control.collection.application.ConnectorSync;
import com.weavo.control.collection.application.InitialChangeResults;
import com.weavo.control.collection.application.InitialEndResults;
import com.weavo.control.collection.application.IssueObservations;
import com.weavo.control.collection.application.RecheckResults;
import com.weavo.control.collection.application.RepairResults;
import com.weavo.control.collection.application.RevisionResults;
import com.weavo.control.collection.application.RevisionStart;
import com.weavo.control.collection.application.RevisionWrites;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.sqs.SqsClient;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
    name = "weavo.analysis.results-enabled",
    havingValue = "true",
    matchIfMissing = true)
@EnableScheduling
public class AnalysisResultListener {
  private static final Logger LOG = LoggerFactory.getLogger(AnalysisResultListener.class);
  private final SqsClient sqs;
  private final String queue;
  private final ObjectMapper json;
  private final CandidateEditResults edits;
  private final InitialAnalysisResults results;
  private final InitialChangeResults changes;
  private final CollectionResults collections;
  private final AppendResults appends;
  private final InitialEndResults ends;
  private final com.weavo.control.project.application.ProjectDeletions deletions;
  private final IssueObservations observations;
  private final RecheckResults rechecks;
  private final RepairResults repairs;
  private final ConnectorSync sync;
  private final RevisionStart revisions;
  private final RevisionWrites preparations;
  private final RevisionResults switches;

  public AnalysisResultListener(
      SqsClient sqs,
      @Value("${weavo.aws.result-queue:${WEAVO_RESULT_QUEUE:control-results}}") String queue,
      ObjectMapper json,
      InitialAnalysisResults results,
      CandidateEditResults edits,
      InitialChangeResults changes,
      CollectionResults collections,
      AppendResults appends,
      InitialEndResults ends,
      RecheckResults rechecks,
      RepairResults repairs,
      ConnectorSync sync,
      RevisionStart revisions,
      RevisionWrites preparations,
      RevisionResults switches,
      IssueObservations observations,
      com.weavo.control.project.application.ProjectDeletions deletions) {
    this.revisions = revisions;
    this.preparations = preparations;
    this.switches = switches;
    this.sync = sync;
    this.repairs = repairs;
    this.rechecks = rechecks;
    this.observations = observations;
    this.appends = appends;
    this.ends = ends;
    this.deletions = deletions;
    this.collections = collections;
    this.changes = changes;
    this.edits = edits;
    this.sqs = sqs;
    this.queue = queue;
    this.json = json;
    this.results = results;
  }

  @Bean
  @Profile("!local & !test")
  static S3Client analysisS3Client() {
    return S3Client.create();
  }

  @Scheduled(fixedDelayString = "${weavo.analysis.result-poll-ms:1000}")
  public void poll() {
    var url = sqs.getQueueUrl(b -> b.queueName(queue)).queueUrl();
    for (var message :
        sqs.receiveMessage(b -> b.queueUrl(url).maxNumberOfMessages(10)).messages()) {
      try {
        var event = json.readTree(message.body());
        var outcome = results.receive(event);
        if (outcome == InitialAnalysisResults.Outcome.UNHANDLED) outcome = edits.receive(event);
        if (outcome == InitialAnalysisResults.Outcome.UNHANDLED) outcome = rechecks.receive(event);
        if (outcome == InitialAnalysisResults.Outcome.UNHANDLED) outcome = repairs.receive(event);
        if (outcome == InitialAnalysisResults.Outcome.UNHANDLED) outcome = sync.receive(event);
        if (outcome == InitialAnalysisResults.Outcome.UNHANDLED) outcome = revisions.receive(event);
        if (outcome == InitialAnalysisResults.Outcome.UNHANDLED) outcome = switches.receive(event);
        if (outcome == InitialAnalysisResults.Outcome.UNHANDLED)
          outcome = preparations.receive(event);
        if (outcome == InitialAnalysisResults.Outcome.UNHANDLED) outcome = changes.receive(event);
        if (outcome == InitialAnalysisResults.Outcome.UNHANDLED)
          outcome = collections.receive(event);
        if (outcome == InitialAnalysisResults.Outcome.UNHANDLED) outcome = appends.receive(event);
        if (outcome == InitialAnalysisResults.Outcome.UNHANDLED) outcome = ends.receive(event);
        if (outcome == InitialAnalysisResults.Outcome.UNHANDLED)
          outcome = observations.receive(event);
        if (outcome == InitialAnalysisResults.Outcome.UNHANDLED) outcome = deletions.receive(event);
        if (outcome != InitialAnalysisResults.Outcome.UNHANDLED)
          sqs.deleteMessage(b -> b.queueUrl(url).receiptHandle(message.receiptHandle()));
      } catch (RuntimeException failure) {
        LOG.warn(
            "Control result not acknowledged: message={}, cause={}",
            message.messageId(),
            failure.getClass().getSimpleName());
      }
    }
  }
}
