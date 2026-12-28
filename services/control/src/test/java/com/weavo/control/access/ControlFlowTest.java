package com.weavo.control.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.weavo.control.analysis.InitialAnalysisProbe;
import com.weavo.control.analysis.application.CandidateApproval;
import com.weavo.control.collection.ActiveRecheckProbe;
import com.weavo.control.collection.AppendResultProbe;
import com.weavo.control.collection.ChangeRepairProbe;
import com.weavo.control.collection.CollectionResultProbe;
import com.weavo.control.collection.CollectionRetryProbe;
import com.weavo.control.collection.InitialCollectionProbe;
import com.weavo.control.collection.ManualCollectionProbe;
import com.weavo.control.collection.RecheckAccessProbe;
import com.weavo.control.collection.RecheckProbe;
import com.weavo.control.collection.RecheckResultProbe;
import com.weavo.control.collection.RepairActivationProbe;
import com.weavo.control.collection.RepairRequestProbe;
import com.weavo.control.collection.RepairResultProbe;
import com.weavo.control.collection.RevisionProbe;
import com.weavo.control.collection.RevisionSwitchProbe;
import com.weavo.control.collection.ScheduleRegistrationProbe;
import com.weavo.control.collection.ScheduledCollectionProbe;
import com.weavo.control.collection.ZeroIssueProbe;
import com.weavo.control.collection.application.AppendResults;
import com.weavo.control.collection.application.CollectionResults;
import com.weavo.control.collection.application.CollectionSlots;
import com.weavo.control.collection.application.CollectionSummary;
import com.weavo.control.collection.application.ConnectorSync;
import com.weavo.control.collection.application.InitialChangeResults;
import com.weavo.control.collection.application.InitialEndResults;
import com.weavo.control.collection.application.IssueObservations;
import com.weavo.control.collection.application.ManualDispatch;
import com.weavo.control.collection.application.ManualRequests;
import com.weavo.control.collection.application.RepairActivation;
import com.weavo.control.collection.application.RepairRequests;
import com.weavo.control.collection.application.RepairResults;
import com.weavo.control.collection.application.RevisionResults;
import com.weavo.control.collection.application.RevisionStart;
import com.weavo.control.collection.application.RevisionSwitch;
import com.weavo.control.collection.application.RevisionWrites;
import com.weavo.control.collection.domain.LatestRecordCoverage;
import com.weavo.control.collection.domain.LatestRecordCoverage.Target;
import com.weavo.control.collection.infrastructure.CollectionInputs;
import com.weavo.control.job.JobHistoryProbe;
import com.weavo.control.job.WorkerJobProbe;
import com.weavo.control.job.application.JobLedger;
import com.weavo.control.project.application.ProjectCreationService;
import com.weavo.testing.FlowSuite;
import com.weavo.testing.HttpStub;
import com.weavo.testing.Messages;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest(
    properties = {
      "WEAVO_ANALYSIS_SERVICE_TOKEN=analysis-test",
      "weavo.data.token=data-test",
      "weavo.auth.token=auth-test"
    })
@AutoConfigureMockMvc
class ControlFlowTest {
  @Autowired com.weavo.control.analysis.application.InitialAnalysisResults results;
  @Autowired com.weavo.control.analysis.application.AnalysisCandidateQuery candidate;
  @Autowired com.weavo.control.job.application.WorkerLeases leases;
  @MockitoBean com.weavo.control.analysis.infrastructure.AnalysisObjects objects;
  @Autowired com.weavo.control.analysis.application.CandidateEditResults editResults;
  @Autowired CandidateApproval approval;
  @Autowired InitialChangeResults initialChanges;
  @Autowired CollectionResults collectionResults;
  @Autowired IssueObservations observations;
  @Autowired AppendResults appends;
  @Autowired CollectionSummary summary;
  @Autowired InitialEndResults ends;
  @Autowired com.weavo.control.project.application.ProjectDeletions deletions;
  @Autowired com.weavo.control.collection.application.RecheckResults rechecks;
  @Autowired ManualDispatch manualDispatch;
  @Autowired ManualRequests manualRequests;
  @Autowired RepairRequests repairRequests;
  @Autowired RepairResults repairResults;
  @Autowired RevisionStart revisionStart;
  @Autowired RevisionWrites revisionWrites;
  @Autowired com.weavo.control.collection.application.FieldFailureEvidence fieldFailures;
  @Autowired RevisionSwitch revisionSwitch;
  @Autowired RevisionResults revisionResults;
  @Autowired RepairActivation repairActivation;
  @Autowired ConnectorSync connectorSync;
  @Autowired CollectionSlots slots;
  @Autowired com.weavo.control.collection.application.ManualExecution manualExecution;
  @MockitoBean CollectionInputs collectionInputs;

  @Value("${weavo.aws.priority-queue:${WEAVO_PRIORITY_QUEUE:collection-priority-jobs}}")
  String priorityQueue;

  @Value("${weavo.aws.scheduled-queue:${WEAVO_SCHEDULED_QUEUE:collection-scheduled-jobs}}")
  String scheduledQueue;

  @Autowired com.weavo.control.job.infrastructure.JobQuery history;

  @Value("${weavo.aws.bucket:weavo-local-artifacts}")
  String bucket;

  @Autowired ProjectCreationService projects;
  @Autowired JobLedger ledger;
  @Autowired com.weavo.control.job.infrastructure.OutboxPublisher outbox;
  @Autowired MockMvc mvc;
  @Autowired JdbcClient db;
  @Autowired ObjectMapper json;
  @Autowired TransactionTemplate transactions;
  @MockitoBean JwtDecoder decoder;
  @MockitoBean AccountAccess accounts;

  @Test
  void retainsDisplacedSnapshotUntilItsLastConsumerFinishes() {
    new CollectionResultProbe(db, json, transactions, ledger, leases, collectionResults, bucket)
        .checkRetirement();
  }

  @Test
  void adoptsFailureEvidenceAndExpiresTheStoredRawValue() {
    new CollectionResultProbe(db, json, transactions, ledger, leases, collectionResults, bucket)
        .checkFieldFailure(fieldFailures, appends);
  }

  @Test
  @org.springframework.transaction.annotation.Transactional
  void approvedRevisionHandsOffToExistingCollectionFlow() throws Exception {
    var begin = approvedRevision(1);
    var change = UUID.fromString(begin.get("parent_job_id").asString());
    var opened = Messages.resultFor(begin, "dataset-end-result");
    ((ObjectNode) opened.get("payload"))
        .put("project_id", begin.get("payload").get("project_id").asString())
        .put("change_job_id", change.toString())
        .put("operation", "BEGIN_CHANGE")
        .put("change_state", "OPEN")
        .putNull("disposition")
        .putArray("committed_appends");
    assertThat(revisionStart.receive(opened).name()).isEqualTo("ACCEPTED");
    assertThat(revisionStart.receive(opened).name()).isEqualTo("DUPLICATE");
    assertThat(
            db.sql(
                    "SELECT count(*) FROM outbox o JOIN job j USING(job_id) WHERE j.parent_job_id=? AND o.message_type='schema.prepare'")
                .param(change)
                .query(Integer.class)
                .single())
        .isEqualTo(1);
  }

  private ObjectNode approvedRevision(int sourceCount) throws Exception {
    var owner = recheckOwner();
    var fixture = manualFixture();
    var project = fixture.project(owner);
    var links = new ArrayList<String>();
    for (int i = 0; i < sourceCount; i++) {
      var example = Messages.example("collection.execute").get("payload");
      ((ObjectNode) example.get("navigation"))
          .put("list_url", "https://school.example/notices/" + i);
      links.add(fixture.connect(project, fixture.source(example), example).toString());
    }
    var published = Messages.example("schema.prepare").get("payload");
    when(collectionInputs.publishedSchema(project)).thenReturn(published);
    var base = "/control/v1/projects/" + project + "/analyses";
    var request = json.createObjectNode().put("mode", "schema_revision");
    request.set("project_source_ids", json.valueToTree(links));
    var response =
        mvc.perform(
                post(base)
                    .header("Authorization", "Bearer recheck-flow")
                    .contentType("application/json")
                    .content(request.toString()))
            .andExpect(status().isAccepted())
            .andReturn()
            .getResponse();
    var analysis = json.readTree(response.getContentAsString()).get("analysis_id").asString();
    var path = base + "/" + analysis;
    var view =
        mvc.perform(get(path).header("Authorization", "Bearer recheck-flow"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse();
    assertThat(json.readTree(view.getContentAsString()).path("mode").asString())
        .isEqualTo("schema_revision");
    var patch = json.createObjectNode().put("expected_revision", 1);
    var field = published.path("schema").path("fields").get(0).path("field_id").asString();
    patch.putArray("fields").addObject().put("field_id", field).put("type", "number");
    var rules = patch.putArray("source_rules");
    for (var link : links) {
      rules
          .addObject()
          .put("project_source_id", link)
          .putArray("field_connectors")
          .addObject()
          .put("field_id", field)
          .put("selector", ".approved-title");
    }
    mvc.perform(
            org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
                    path + "/candidate")
                .header("Authorization", "Bearer recheck-flow")
                .contentType("application/json")
                .content(patch.toString()))
        .andExpect(status().is2xxSuccessful());
    revalidateRevision(project, analysis, field, links);
    var change = approveRevision(path);
    assertThat(approveRevision(path)).isEqualTo(change);
    var begin =
        (ObjectNode)
            json.readTree(
                db.sql(
                        "SELECT o.payload FROM outbox o JOIN job j USING(job_id) WHERE j.parent_job_id=?")
                    .param(change)
                    .query(String.class)
                    .single());
    var data = begin.get("payload");
    assertThat(begin.get("parent_job_id").asString()).isEqualTo(change.toString());
    assertThat(data.get("operation").asString()).isEqualTo("BEGIN_CHANGE");
    assertThat(data.get("change_type").asString()).isEqualTo("SCHEMA_REVISION");
    assertThat(data.get("expected_schema_version").asInt()).isEqualTo(1);
    assertThat(data.get("target_schema_version").asInt()).isEqualTo(2);
    assertThat(data.get("target_project_source_ids").valueStream().map(JsonNode::asString).toList())
        .containsExactlyInAnyOrderElementsOf(links);
    return begin;
  }

  private void revalidateRevision(UUID project, String analysis, String field, List<String> links) {
    var command =
        json.readTree(
            db.sql(
                    "SELECT payload FROM outbox WHERE payload->'payload'->>'analysis_id'=? AND payload->'payload'->>'revision'='2'")
                .param(analysis)
                .query(String.class)
                .single());
    var job = UUID.fromString(command.get("job_id").asString());
    var attempt = UUID.randomUUID();
    assertThat(leases.claim("ANALYSIS", job, attempt).status()).isEqualTo("ACQUIRED");
    var event = Messages.resultFor((ObjectNode) command, "analysis.completed");
    var payload = (ObjectNode) event.get("payload");
    payload
        .put("attempt_id", attempt.toString())
        .put("purpose", "REVALIDATE")
        .put("analysis_id", analysis)
        .put("project_id", project.toString())
        .put("revision", 2)
        .putNull("recommendation_sample_count")
        .set("candidate", command.get("payload").get("current_candidate"));
    var template = (ObjectNode) payload.get("source_results").get(0);
    var rows = payload.putArray("source_results");
    for (var link : links) {
      var row = template.deepCopy().put("project_source_id", link).putNull("intermediate_ref");
      rows.add(row);
      var key =
          "analysis/"
              + analysis
              + "/revisions/2/"
              + link
              + "/"
              + job
              + "/"
              + attempt
              + "/sample.json";
      row.putObject("sample_ref").put("bucket", bucket).put("key", key);
      var sample =
          json.createObjectNode()
              .put("format_version", 1)
              .put("analysis_id", analysis)
              .put("project_id", project.toString())
              .put("project_source_id", link)
              .put("revision", 2);
      var sampleField =
          sample
              .putArray("samples")
              .addObject()
              .put("sample_index", 0)
              .putNull("source_url")
              .putArray("fields")
              .addObject()
              .put("field_id", field)
              .put("status", "SUCCESS")
              .put("match_count", 1)
              .put("value", 7)
              .putNull("error");
      sampleField.putNull("failure_raw_ref").putNull("failure_expires_at");
      sampleField.putArray("raw_values").add("7");
      when(objects.read(row.get("sample_ref"), key)).thenReturn(sample);
    }
    assertThat(editResults.receive(event).name()).isEqualTo("ACCEPTED");
  }

  private UUID approveRevision(String path) throws Exception {
    var response =
        mvc.perform(
                post(path + "/approve")
                    .header("Authorization", "Bearer recheck-flow")
                    .contentType("application/json")
                    .content(json.createObjectNode().put("candidate_revision", 2).toString()))
            .andExpect(status().isAccepted())
            .andReturn()
            .getResponse();
    return UUID.fromString(json.readTree(response.getContentAsString()).get("job_id").asString());
  }

  @Test
  void manualRequestsFinishOnlyAfterTheirOwnResultsSettle() {
    new com.weavo.control.collection.ManualSummaryProbe(db, transactions, manualExecution).verify();
  }

  @Test
  void retryIsLimitedToTransientFailuresWithinTheCollectionBudget() {
    new CollectionRetryProbe(
            new CollectionResultProbe(
                db, json, transactions, ledger, leases, collectionResults, bucket))
        .verifyLimits();
  }

  private UUID recheckOwner() {
    var owner = UUID.randomUUID();
    var token =
        Jwt.withTokenValue("recheck-flow").header("alg", "RS256").subject(owner.toString()).build();
    when(decoder.decode("recheck-flow")).thenReturn(token);
    when(accounts.lookup(owner)).thenReturn(AccountAccess.Status.ACTIVE);
    return owner;
  }

  @Test
  void aVerifiedPublicSourceCollectsAgainWithoutOpeningAChange() {
    var collected =
        new CollectionResultProbe(
            db, json, transactions, ledger, leases, collectionResults, bucket);
    var prior =
        new RecheckResultProbe(
            collected, mvc, ends, rechecks, objects, collectionInputs, initialChanges, appends);
    new ActiveRecheckProbe(prior, manualDispatch).verify(recheckOwner());
  }

  @Test
  void recheckFailuresPreserveTheOpenIssueAndPublishedSources() {
    var collected =
        new CollectionResultProbe(
            db, json, transactions, ledger, leases, collectionResults, bucket);
    new RecheckResultProbe(
            collected, mvc, ends, rechecks, objects, collectionInputs, initialChanges, appends)
        .verifyFailures(recheckOwner());
  }

  @Test
  void recheckRequiresAnOwnedSourceAndOpenZeroIssue() {
    new RecheckAccessProbe(
            new CollectionResultProbe(
                db, json, transactions, ledger, leases, collectionResults, bucket),
            mvc)
        .verify(recheckOwner());
  }

  private ZeroIssueProbe zeroFixture() {
    return new ZeroIssueProbe(
        new CollectionResultProbe(
            db, json, transactions, ledger, leases, collectionResults, bucket),
        observations);
  }

  @Test
  void verifiedRepairDoesNotActivateRulesBeforeSynchronization() {
    var collected =
        new CollectionResultProbe(
            db, json, transactions, ledger, leases, collectionResults, bucket);
    var requests =
        new RepairRequestProbe(
            manualFixture(), manualRequests, collected, observations, appends, repairRequests);
    new RepairResultProbe(requests, repairResults, objects).verifySuccess();
  }

  @Test
  void storedRepairRequiresOwnerApprovalAndCoverageOfAllActiveSources() {
    var collected =
        new CollectionResultProbe(
            db, json, transactions, ledger, leases, collectionResults, bucket);
    var requests =
        new RepairRequestProbe(
            manualFixture(), manualRequests, collected, observations, appends, repairRequests);
    var probe = new RepairResultProbe(requests, repairResults, objects);
    probe.verifyApproval(approval, candidate, editResults, false);
    probe.verifyApproval(approval, candidate, editResults, true);
  }

  @Test
  void markedProjectStartsItsOwnSchemaReview(
      @Autowired com.weavo.control.analysis.application.RevisionCandidates revisions,
      @Autowired com.weavo.control.analysis.application.CandidateEditing editing) {
    var collected =
        new CollectionResultProbe(
            db, json, transactions, ledger, leases, collectionResults, bucket);
    var requests =
        new RepairRequestProbe(
            manualFixture(), manualRequests, collected, observations, appends, repairRequests);
    new RepairResultProbe(requests, repairResults, objects)
        .verifyProjectReview(revisions, editing, editResults, approval, history);
  }

  @Test
  void rejectsUnrelatedIngestionIssues() {
    zeroFixture().verifyIngestion();
  }

  @Test
  void lateFieldErrorsBelongOnlyToTheLatestPartialAppend() {
    zeroFixture().verifyLateAppendIssue(appends);
  }

  @Test
  void sharedAndFieldNavigationFailuresPreserveTheirOwnScope() {
    zeroFixture().verifyNavigationFailure(true);
    zeroFixture().verifyNavigationFailure(false);
  }

  @Test
  void appendFailureKeepsTheIngestionJobAndAnyReportedFields() {
    zeroFixture().verifyFailedAppend(appends, true);
    zeroFixture().verifyFailedAppend(appends, false);
  }

  @Test
  void sharedEmptyListAndPerConnectionZeroHaveDifferentRecipients() {
    zeroFixture().verifyScope();
  }

  @Test
  void emptyInitialCollectionAbandonsOnlyAfterCompletion() {
    zeroFixture().verifyInitial();
  }

  private ManualCollectionProbe manualFixture() {
    return new ManualCollectionProbe(
        db, mvc, json, transactions, manualDispatch, collectionInputs, priorityQueue);
  }

  private ChangeRepairProbe changeRepairFixture() {
    var collected =
        new CollectionResultProbe(
            db, json, transactions, ledger, leases, collectionResults, bucket);
    var manual = manualFixture();
    var requests =
        new RepairRequestProbe(
            manual, manualRequests, collected, observations, appends, repairRequests);
    var verified = new RepairResultProbe(requests, repairResults, objects);
    var revision =
        new RevisionProbe(
            manual, collected, revisionStart, revisionWrites, () -> approvedRevision(2));
    return new ChangeRepairProbe(
        new InitialCollectionProbe(db, json, transactions, approval, initialChanges, bucket),
        new RevisionSwitchProbe(revision, revisionSwitch, revisionResults, initialChanges),
        new RepairActivationProbe(verified, repairActivation, connectorSync),
        ends);
  }

  @Test
  @org.springframework.transaction.annotation.Transactional
  void initialRepairWaitsForThePendingGuardAndFinishesAfterAppend() {
    changeRepairFixture().initialRepair();
  }

  @Test
  @org.springframework.transaction.annotation.Transactional
  void revisionRepairSwitchesOnlyTheRepairedConnectorAfterBothPrepares() {
    changeRepairFixture().revisionRepair(false);
  }

  @Test
  @org.springframework.transaction.annotation.Transactional
  void revisionRepairReplacesAFailedPrepareWithANewFullCollection() {
    changeRepairFixture().revisionRepair(true);
  }

  @Test
  @org.springframework.transaction.annotation.Transactional
  void rejectedPendingGuardDoesNotPublishOrRecollect() {
    changeRepairFixture().rejectedSync();
  }

  private ScheduledCollectionProbe scheduledFixture() {
    return new ScheduledCollectionProbe(
        manualFixture(), slots, leases, collectionResults, scheduledQueue);
  }

  @Test
  void unconfirmedScheduleIsNotMarkedAsRegisteredAndCanBeRetried() {
    ScheduleRegistrationProbe.verifyUnconfirmed(manualFixture());
  }

  @Test
  void deferredSlotSharesThePriorityRunWithAManualRequest() {
    scheduledFixture().verifyRetryWithManual(manualRequests);
  }

  @Test
  void rejectedInitialChangeDoesNotStartOrCloseAnUnconfirmedChange() {
    new InitialCollectionProbe(db, json, transactions, approval, initialChanges, bucket)
        .verifyRejectedBegin();
  }

  @Test
  void recoverableAppendFailureKeepsInitialChangeOpen() {
    var collected =
        new CollectionResultProbe(
            db, json, transactions, ledger, leases, collectionResults, bucket);
    new AppendResultProbe(db, json, collected, appends, summary, ends, history)
        .verifyPendingRecovery();
  }

  @Test
  void aPreparedOnlySourceChangeKeepsVersionOnePrivateUntilItCollectsAgain() {
    var fixture =
        new com.weavo.control.collection.SourceChangeProbe(
            db,
            json,
            mvc,
            transactions,
            recheckOwner(),
            collectionInputs,
            objects,
            leases,
            editResults,
            initialChanges,
            collectionResults,
            appends,
            ends,
            bucket);
    for (boolean retain : List.of(true, false)) {
      var result =
          fixture.observe(
              json.createObjectNode()
                  .put("message", "dataset-update-sources-result")
                  .put("unpublished", true)
                  .put("retain", retain));
      assertThat(result).isEqualTo(Map.of("datasetRevision", 0L, "activeSources", 0));
    }
  }

  @Test
  void holdsProjectDeletionUntilArtifactRetirementCompletes() {
    new com.weavo.control.project.DeletionProbe(
            db, mvc, json, transactions, deletions, recheckOwner())
        .verifyWaitsForArtifacts();
  }

  @TestFactory
  List<DynamicTest> contractFlows() throws Exception {
    var workers = new WorkerJobProbe(ledger, db, mvc, json);
    var probe =
        new com.weavo.control.analysis.AnalysisResultProbe(
            db, ledger, leases, results, candidate, objects, transactions);
    var bindings =
        new java.util.HashMap<String, FlowSuite.Probe>(
            Map.<String, FlowSuite.Probe>of(
                "analysisResult",
                probe::observe,
                "control-revision-race",
                probe::observe,
                "startAnalysis",
                input -> {
                  var owner = UUID.randomUUID();
                  var token =
                      Jwt.withTokenValue("analysis-flow")
                          .header("alg", "RS256")
                          .subject(owner.toString())
                          .build();
                  when(decoder.decode("analysis-flow")).thenReturn(token);
                  when(accounts.lookup(owner)).thenReturn(AccountAccess.Status.ACTIVE);
                  return new InitialAnalysisProbe(projects, db, mvc, json, transactions)
                      .observe(input, owner);
                },
                "control-deadline",
                input -> workers.deadline(input, outbox),
                "control-claim",
                workers::claimRace,
                "control-heartbeat",
                workers::staleHeartbeat,
                "createProject",
                this::observeCreation,
                "latestTargets",
                input -> {
                  var source = UUID.randomUUID();
                  var requested = targets(input.path("requested"));
                  var returned = targets(input.path("returned"));
                  try {
                    LatestRecordCoverage.verify(
                        source,
                        requested,
                        input.path("wrongSource").asBoolean(false) ? UUID.randomUUID() : source,
                        returned);
                    return Map.of("valid", true);
                  } catch (IllegalArgumentException invalid) {
                    return Map.of("valid", false);
                  }
                },
                "account",
                input -> {
                  var user = UUID.randomUUID();
                  try (var stub = new HttpStub()) {
                    stub.expect(
                        "GET",
                        "/internal/v1/accounts/" + user + "/access-status",
                        200,
                        "{\"user_id\":\""
                            + user
                            + "\",\"access_status\":\""
                            + input.path("state").stringValue()
                            + "\"}");
                    return Map.of(
                        "decision",
                        new AccountAccessClient(stub.origin(), "test-service").lookup(user).name());
                  }
                }));
    FlowSuite.Probe edit =
        input -> {
          var owner = UUID.randomUUID();
          var token =
              Jwt.withTokenValue("candidate-edit")
                  .header("alg", "RS256")
                  .subject(owner.toString())
                  .build();
          when(decoder.decode("candidate-edit")).thenReturn(token);
          when(accounts.lookup(owner)).thenReturn(AccountAccess.Status.ACTIVE);
          return new com.weavo.control.analysis.CandidateEditProbe(
                  db, mvc, json, transactions, editResults, objects, leases, owner)
              .observe(input);
        };
    for (String binding :
        List.of(
            "excludeSource", "retrySource", "retryResult", "editCandidate", "cancel", "approve"))
      bindings.put(binding, edit);
    var collection =
        new InitialCollectionProbe(db, json, transactions, approval, initialChanges, bucket);
    for (String id :
        List.of(
            "control-initial-open",
            "control-initial-collect",
            "control-prepare-failed",
            "control-schema-check")) bindings.put(id, collection::observe);
    var collected =
        new CollectionResultProbe(
            db, json, transactions, ledger, leases, collectionResults, bucket);
    for (String id :
        List.of(
            "control-ingest-targets",
            "control-collection-result",
            "control-no-change",
            "control-no-candidates",
            "control-skip-summary")) bindings.put(id, collected::observe);
    var revision =
        new RevisionProbe(
            manualFixture(), collected, revisionStart, revisionWrites, () -> approvedRevision(2));
    for (String id :
        List.of(
            "control-revision",
            "control-blocked",
            "control-guard",
            "control-revision-fail",
            "control-revise-user")) bindings.put(id, revision::observe);
    var replacement =
        new RevisionSwitchProbe(revision, revisionSwitch, revisionResults, initialChanges);
    for (String id :
        List.of(
            "control-replace-result",
            "control-reconcile",
            "control-schema-reconcile",
            "control-already-applied")) bindings.put(id, replacement::observe);
    var repairs =
        new RepairRequestProbe(
            manualFixture(), manualRequests, collected, observations, appends, repairRequests);
    for (String id :
        List.of(
            "control-navigation",
            "control-connector",
            "control-connector-wait",
            "control-missing-baseline")) bindings.put(id, repairs::observe);
    var repaired = new RepairResultProbe(repairs, repairResults, objects);
    bindings.put("control-navigation-review", repaired::observe);
    bindings.put("control-connector-review", repaired::observe);
    var activation = new RepairActivationProbe(repaired, repairActivation, connectorSync);
    for (String id :
        List.of("control-navigation-recover", "control-connector-sync", "control-connector-result"))
      bindings.put(id, activation::observe);
    var zero = new ZeroIssueProbe(collected, observations);
    for (String id : List.of("control-zero-list", "control-zero-values", "control-late-issue"))
      bindings.put(id, zero::observe);
    var appended = new AppendResultProbe(db, json, collected, appends, summary, ends, history);
    bindings.put("control-notify", appended::notification);
    FlowSuite.Probe resume =
        input ->
            new RecheckResultProbe(
                    collected,
                    mvc,
                    ends,
                    rechecks,
                    objects,
                    collectionInputs,
                    initialChanges,
                    appends)
                .observe(recheckOwner(), input);
    bindings.put("control-recheck", resume);
    bindings.put("control-recheck-published", resume);
    bindings.put(
        "control-recheck-wait",
        input -> new RecheckProbe(collected, mvc, ends).observe(recheckOwner(), input));
    bindings.put("control-read-again", input -> appended.reread(input, initialChanges));
    bindings.put("control-transient", new CollectionRetryProbe(collected)::observe);
    for (String id :
        List.of(
            "control-ingest-result",
            "control-scheduled-summary",
            "control-initial-summary",
            "control-initial-all-failed",
            "control-end-result")) bindings.put(id, appended::observe);
    FlowSuite.Probe history =
        input -> {
          var owner = UUID.randomUUID();
          var token =
              Jwt.withTokenValue("job-history")
                  .header("alg", "RS256")
                  .subject(owner.toString())
                  .build();
          when(decoder.decode("job-history")).thenReturn(token);
          when(accounts.lookup(owner)).thenReturn(AccountAccess.Status.ACTIVE);
          return new JobHistoryProbe(db, mvc, json, transactions, owner).observe(input);
        };
    bindings.put("control-recent", history);
    bindings.put("control-manual-scope", history);
    FlowSuite.Probe manual =
        input -> {
          var owner = UUID.randomUUID();
          var token =
              Jwt.withTokenValue("manual-flow")
                  .header("alg", "RS256")
                  .subject(owner.toString())
                  .build();
          when(decoder.decode("manual-flow")).thenReturn(token);
          when(accounts.lookup(owner)).thenReturn(AccountAccess.Status.ACTIVE);
          return manualFixture().observe(owner, input);
        };
    for (String id :
        List.of(
            "control-manual-project",
            "control-manual-source",
            "control-manual-empty",
            "control-manual-queue",
            "control-latest-error")) bindings.put(id, manual);
    var scheduled = scheduledFixture();
    for (String id :
        List.of(
            "control-schedule", "control-scheduled", "control-slot", "control-schedule-removed"))
      bindings.put(id, scheduled::observe);
    var registrations = new ScheduleRegistrationProbe(manualFixture(), collection, slots);
    for (String id :
        List.of(
            "control-schedule-change",
            "control-existing-schedule",
            "control-register",
            "control-uncertain",
            "control-schedule-update",
            "control-last-schedule",
            "control-schedule-failure")) bindings.put(id, registrations::observe);
    var mappings = new SourceMappingProbe(db, mvc, json, transactions);
    for (String id :
        List.of(
            "control-resolve", "control-resolve-approved", "control-access", "control-bad-token"))
      bindings.put(id, input -> mappings.observe(id, input));
    bindings.put("settings", this::settings);
    var races =
        new CollectionResultProbe(
            db, json, transactions, ledger, leases, collectionResults, bucket);
    bindings.put(
        "race",
        in ->
            races.race(
                in,
                outbox,
                (sqs, receiver) ->
                    new com.weavo.control.analysis.infrastructure.AnalysisResultListener(
                        sqs,
                        "result",
                        json,
                        results,
                        editResults,
                        initialChanges,
                        receiver,
                        appends,
                        ends,
                        rechecks,
                        repairResults,
                        connectorSync,
                        revisionStart,
                        revisionWrites,
                        revisionResults,
                        observations,
                        deletions)));
    for (var key :
        List.of(
            "control-schema",
            "control-add",
            "control-add-collect",
            "control-add-failed",
            "control-zero-delete",
            "control-delete-preview",
            "control-delete-unavailable",
            "control-delete-open",
            "control-source-result",
            "control-mixed",
            "control-metadata-result"))
      bindings.put(
          key,
          in ->
              new com.weavo.control.collection.SourceChangeProbe(
                      db,
                      json,
                      mvc,
                      transactions,
                      recheckOwner(),
                      collectionInputs,
                      objects,
                      leases,
                      editResults,
                      initialChanges,
                      collectionResults,
                      appends,
                      ends,
                      bucket)
                  .observe(in));
    for (String key :
        List.of(
            "control-delete", "control-delete-failed", "control-shared-delete", "control-withdraw"))
      bindings.put(
          key,
          in ->
              new com.weavo.control.project.DeletionProbe(
                      db, mvc, json, transactions, deletions, recheckOwner())
                  .observe(in));
    bindings.put(
        "control-retention",
        new com.weavo.control.project.ArtifactCleanupProbe(db, json, transactions, bucket)
            ::retention);
    return FlowSuite.tests("control", bindings);
  }

  private Object settings(JsonNode in) {
    return transactions.execute(tx -> {
      tx.setRollbackOnly();
      try {
        var owner = recheckOwner();
        var fixture = manualFixture();
        var owned = new ArrayList<UUID>();
        var foreign = new ArrayList<UUID>();
        for (int i = 0; i < in.path("owned").asInt(1); i++) owned.add(fixture.project(owner));
        for (int i = 0; i < in.path("notOwned").asInt(1); i++)
          foreign.add(fixture.project(UUID.randomUUID()));
        String path = "/control/v1/projects";
        String auth = "Bearer recheck-flow";
        var list =
            json.readTree(
                    mvc.perform(get(path).header("Authorization", auth))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsByteArray())
                .get("projects");
        var ids =
            list.valueStream()
                .map(v -> UUID.fromString(v.get("project_id").stringValue()))
                .toList();
        if (in.has("owned"))
          return Map.of(
              "listed", ids.size(), "foreign", ids.stream().filter(foreign::contains).count());
        var id = owned.getFirst();
        db.sql("UPDATE project SET email_enabled=true WHERE project_id=?").param(id).update();
        var body =
            json.createObjectNode()
                .put("name", in.get("name").stringValue())
                .put("email_enabled", in.get("emailEnabled").booleanValue());
        var request =
            org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
                    path + "/" + id)
                .header("Authorization", auth)
                .contentType("application/json");
        mvc.perform(request.content(body.toString())).andExpect(status().isOk());
        mvc.perform(request.content("{\"purpose\":\"other\"}")).andExpect(status().isBadRequest());
        mvc.perform(
                org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
                        path + "/" + foreign.getFirst())
                    .header("Authorization", auth)
                    .contentType("application/json")
                    .content(body.toString()))
            .andExpect(status().isNotFound());
        var detail =
            json.readTree(
                mvc.perform(get(path + "/" + id).header("Authorization", auth))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsByteArray());
        assertThat(detail.get("status").stringValue()).isEqualTo("ACTIVE");
        assertThat(
                db.sql("SELECT count(*) FROM outbox JOIN job USING(job_id) WHERE project_id=?")
                    .param(id)
                    .query(Integer.class)
                    .single())
            .isZero();
        return Map.of(
            "emailEnabled",
            detail.get("email_enabled").booleanValue(),
            "name",
            detail.get("name").stringValue(),
            "purposeChanged",
            !detail.get("purpose").stringValue().equals("notices"));
      } catch (Exception e) {
        throw new AssertionError(e);
      }
    });
  }

  private Object observeCreation(JsonNode input) {
    return transactions.execute(tx -> {
      tx.setRollbackOnly();
      try {
        return replayCreation(input);
      } catch (Exception e) {
        throw new AssertionError("프로젝트 생성 검증 실패", e);
      }
    });
  }

  private Object replayCreation(JsonNode input) throws Exception {
    var owner = UUID.randomUUID();
    var key = UUID.randomUUID().toString();
    var jwt = Jwt.withTokenValue("flow").header("alg", "RS256").subject(owner.toString()).build();
    when(decoder.decode("flow")).thenReturn(jwt);
    when(accounts.lookup(owner)).thenReturn(AccountAccess.Status.ACTIVE);
    var urls =
        input.has("urls") ? input.get("urls") : json.valueToTree(List.of("https://a.example"));
    var body =
        json.createObjectNode()
            .put("name", "공지")
            .put("purpose", "학교 공지")
            .put("email_enabled", true);
    body.set("source_urls", urls);
    var request =
        post("/control/v1/projects")
            .header("Authorization", "Bearer flow")
            .header("Idempotency-Key", key)
            .contentType("application/json");
    var first =
        mvc.perform(request.content(json.writeValueAsBytes(body)))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse();
    boolean conflict = input.path("changedBody").asBoolean(false);
    if (conflict) body.put("name", "수정");
    var second =
        mvc.perform(request.content(json.writeValueAsBytes(body))).andReturn().getResponse();
    var projects =
        db.sql("SELECT count(*) FROM project WHERE owner_id=?")
            .param(owner)
            .query(Integer.class)
            .single();
    if (conflict) return Map.of("http", second.getStatus(), "projects", projects);
    var projectId =
        UUID.fromString(
            json.readTree(first.getContentAsByteArray()).get("project_id").stringValue());
    var response =
        mvc.perform(
                get("/control/v1/projects/{p}/sources", projectId)
                    .header("Authorization", "Bearer flow"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse();
    var sources = json.readTree(response.getContentAsByteArray()).get("sources");
    var stored =
        db.sql(
                "SELECT project_source_id, submitted_list_url FROM project_source WHERE project_id=? ORDER BY project_source_id")
            .param(projectId)
            .query((rs, row) -> Map.entry(rs.getString(1), rs.getString(2)))
            .list();
    var observed = new java.util.ArrayList<Map.Entry<String, String>>();
    for (var source : sources) {
      observed.add(
          Map.entry(
              source.get("project_source_id").stringValue(), source.get("list_url").stringValue()));
      assertThat(source.get("status").stringValue()).isEqualTo("PENDING");
    }
    assertThat(observed).containsExactlyInAnyOrderElementsOf(stored);
    var jobs =
        db.sql(
                "SELECT count(*) FROM job JOIN project USING(project_id) WHERE owner_id=? AND job_type='ANALYSIS'")
            .param(owner)
            .query(Integer.class)
            .single();
    return Map.of(
        "projects",
        projects,
        "sources",
        sources.size(),
        "analysisJobs",
        jobs,
        "sameProject",
        second.getStatus() == 201
            && json.readTree(first.getContentAsByteArray())
                .get("project_id")
                .equals(json.readTree(second.getContentAsByteArray()).get("project_id")));
  }

  private List<Target> targets(JsonNode values) {
    var result = new java.util.ArrayList<Target>();
    for (var value : values)
      result.add(
          new Target(new UUID(0, value.get(0).intValue()), new UUID(0, value.get(1).intValue())));
    return result;
  }
}
