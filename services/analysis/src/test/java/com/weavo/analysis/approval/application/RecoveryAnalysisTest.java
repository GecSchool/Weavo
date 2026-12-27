package com.weavo.analysis.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.weavo.analysis.job.application.AnalysisJobHandlers;
import com.weavo.analysis.job.application.AnalysisJobHandlers.Purpose;
import com.weavo.analysis.job.infrastructure.messaging.AnalysisJobProcessor;
import com.weavo.analysis.job.infrastructure.messaging.ContractJson;
import com.weavo.analysis.job.infrastructure.messaging.Messages.*;
import com.weavo.analysis.joint.application.AnalysisArtifacts;
import com.weavo.analysis.source.application.SourceCandidate;
import com.weavo.analysis.source.application.SourceValidation;
import com.weavo.extraction.FieldExtractor;
import com.weavo.extraction.FieldValueConverter.Type;
import com.weavo.extraction.FieldValueProcessor;
import com.weavo.siteaccess.SiteAccessException;
import com.weavo.siteaccess.SiteAccessException.Kind;
import com.weavo.siteaccess.rule.FieldConnector;
import com.weavo.siteaccess.rule.FieldConnector.Location;
import com.weavo.siteaccess.rule.Navigation;
import com.weavo.siteaccess.rule.Navigation.AccessMethod;
import com.weavo.siteaccess.rule.Navigation.ListAccess;
import com.weavo.siteaccess.rule.Navigation.Pagination;
import com.weavo.siteaccess.rule.Navigation.PaginationType;
import com.weavo.worker.application.AttemptContext;
import com.weavo.worker.application.JobProcessor.Job;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

public class RecoveryAnalysisTest {
  public static Object recover(tools.jackson.databind.JsonNode in) throws Exception {
    var storage = new LinkedHashMap<String, byte[]>();
    var artifacts = artifacts(storage);
    var targets = new ArrayList<TestTarget>();
    var observed = new LinkedHashMap<String, List<String>>();
    for (int i = 0; i < in.path("available").size(); i++) {
      int count = in.path("available").get(i).intValue();
      var values = IntStream.range(0, Math.max(count, 1)).mapToObj(n -> "Notice " + n).toList();
      var target = target(values.subList(0, count));
      if (count == 0) {
        assertThat(in.path("sample").get(i).booleanValue()).isTrue();
        var approved = FinalAnalysis.source(target.baseline().schema(), target.config());
        var command = request(Purpose.REPAIR_CONNECTOR, List.of(target));
        target =
            target.withSample(
                new ApprovalSamples(artifacts)
                    .save(
                        id(),
                        command,
                        command.projectId(),
                        target.baseline().projectSourceId(),
                        verify(approved, values).samples(),
                        attempt()));
      }
      targets.add(target);
      observed.put(target.fieldId(), values.subList(0, in.path("matched").get(i).intValue()));
    }
    var repair =
        new RecoveryAnalysis(
            (approved, previous, failure, purpose, shared, attempt) ->
                proposal(targets.getFirst(), ".fixed-list", ".title"),
            (rules, comparison, attempt) ->
                verify(rules, observed.get(rules.fields().getFirst().connector().fieldId())),
            (rules, purpose, affected, comparison, attempt) -> {
              throw new AssertionError("Shared navigation only");
            },
            artifacts);
    var result = repair.execute(id(), request(Purpose.REPAIR_NAVIGATION, targets), attempt());
    boolean canApply = "SUCCEEDED".equals(result.status()) && result.candidate() != null;
    var reviews = new ArrayList<Integer>();
    for (var row : result.sourceResults()) {
      if ("FAILED".equals(row.validationStatus())) {
        assertThat(row.error().details()).containsEntry("reason", "RECOVERY_VALUES_MISMATCH");
        assertThat(result.schemaChangeRequired()).isFalse();
        int index =
            targets.stream()
                .map(s -> s.baseline().projectSourceId())
                .toList()
                .indexOf(row.projectSourceId());
        assertThat(index).isNotNegative();
        reviews.add(index);
      }
    }
    assertThat(result.sourceResults()).hasSize(targets.size());
    if (canApply) {
      assertThat(result.candidate().sourceConfigs()).hasSize(targets.size());
      assertThat(reviews).isEmpty();
      return Map.of("canApply", true);
    }
    return Map.of("canApply", false, "reviewIndexes", reviews);
  }

  private static final String URL = "https://source.example/notices";
  private static final Instant NOW = Instant.parse("2026-11-24T00:00:00Z");

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void stopsAllRecoveryTargetsOnExplicitAccessDenial(boolean duringProposal) throws Exception {
    var target = target(List.of("Notice"));
    var command = request(Purpose.REPAIR_NAVIGATION, List.of(target, target(List.of("Other"))));
    var proposals = new AtomicInteger();
    var checks = new AtomicInteger();
    var repair =
        new RecoveryAnalysis(
            (rules, previous, failure, purpose, shared, attempt) -> {
              proposals.incrementAndGet();
              if (duringProposal) {
                throw new SiteAccessException(Kind.ACCESS_BLOCKED, "Fixture denial");
              }
              return proposal(target, ".new-list", ".new-text");
            },
            (rules, comparison, attempt) -> {
              checks.incrementAndGet();
              return new SourceValidation.Verification(
                  null, List.of(), new SourceValidation.Failure("ACCESS", null, "ACCESS_BLOCKED"));
            },
            (rules, purpose, affected, comparison, attempt) -> {
              throw new AssertionError("Expected a shared navigation recovery");
            },
            artifacts(new LinkedHashMap<>()));

    var result = repair.execute(id(), command, attempt());
    assertThat(result.status()).isEqualTo("FAILED");
    assertThat(result.candidate()).isNull();
    assertThat(result.schemaChangeRequired()).isFalse();
    assertThat(proposals.get()).isEqualTo(1);
    assertThat(checks.get()).isEqualTo(duringProposal ? 0 : 1);
    assertThat(result.error().code()).isEqualTo("ACCESS_BLOCKED");
    assertThat(result.error().retryable()).isFalse();
    assertThat(result.sourceResults())
        .hasSize(2)
        .allSatisfy(sourceResult -> {
          assertThat(sourceResult.validationStatus()).isEqualTo("UNVERIFIABLE");
          assertThat(sourceResult.error()).isEqualTo(result.error());
          assertThat(sourceResult.sampleRef()).isNull();
        });
  }

  @Test
  void rejectsADifferentApprovedSchemaEvenAtTheSameConnectorRevision() throws Exception {
    var target = target(List.of("Notice"));
    var original = request(Purpose.REPAIR_CONNECTOR, List.of(target));
    var wrongSchema =
        new Schema(
            List.of(
                new SchemaField(
                    target.fieldId(), "title", "Title", null, 0, "number", false, null)));
    var current =
        new Candidate(
            wrongSchema, original.currentCandidate().sourceConfigs(), List.of(), List.of());
    var request =
        new AnalysisExecute(
            original.analysisId(),
            original.projectId(),
            original.purpose(),
            original.revision(),
            null,
            30,
            null,
            current,
            original.recoveryBaselines(),
            original.failureContext(),
            null);
    var repair =
        new RecoveryAnalysis(
            (rules, previous, failure, purpose, shared, attempt) -> {
              throw new AssertionError("Do not propose against mismatched approved inputs");
            },
            (rules, comparison, attempt) -> {
              throw new AssertionError("Do not open the source");
            },
            (rules, purpose, affected, comparison, attempt) -> {
              throw new AssertionError("Do not open the source");
            },
            artifacts(new LinkedHashMap<>()));
    var result = repair.execute(id(), request, attempt());
    assertThat(result.status()).isEqualTo("FAILED");
    assertThat(result.candidate()).isNull();
    assertThat(result.sourceResults().getFirst().validationStatus()).isEqualTo("UNVERIFIABLE");
    assertThat(result.error().details())
        .containsEntry("reason", "INCONSISTENT_APPROVED_RECOVERY_RULES");
  }

  @Test
  void returnsVerifiedEvidenceForManualSchemaApprovalWithoutAutoApplyingIt() throws Exception {
    var original = target(List.of());
    String field = original.fieldId();
    var schema =
        new Schema(
            List.of(new SchemaField(field, "title", "Title", null, 0, "number", false, null)));
    var baseline =
        new RecoveryBaseline(
            original.baseline().projectId(),
            original.baseline().projectSourceId(),
            1L,
            2L,
            List.of(new LatestRecord(Map.of(field, new BigDecimal("1")))),
            null,
            schema,
            original.config().fieldConnectors());
    var target = new TestTarget(field, original.config(), baseline);
    var proposed = proposal(target, ".original-list", ".new-text");
    var attempts = new AtomicInteger();
    var storage = new LinkedHashMap<String, byte[]>();
    var repair =
        new RecoveryAnalysis(
            (approved, previous, failure, purpose, shared, attempt) -> {
              attempts.incrementAndGet();
              return proposed;
            },
            (rules, comparison, attempt) -> {
              throw new AssertionError("Connector-only repair");
            },
            (rules, purpose, affected, comparison, attempt) ->
                new SourceValidation.RepairCheck(
                    rules, verify(rules, List.of("No longer a number"))),
            artifacts(storage));
    var result =
        repair.execute(id(), request(Purpose.REPAIR_CONNECTOR, List.of(target)), attempt());
    assertThat(attempts.get()).isEqualTo(3);
    assertThat(result.schemaChangeRequired()).isTrue();
    assertThat(result.candidate().schema().fields().getFirst().type()).isEqualTo("string");
    assertThat(result.sourceResults().getFirst().sampleRef()).isNotNull();
  }

  @ParameterizedTest
  @ValueSource(ints = {1, 2, 3})
  void restoresOnlyTheFailedConnectorAfterEveryDbRecordMatches(int count) throws Exception {
    var target = target(IntStream.range(0, count).mapToObj(index -> "Notice " + index).toList());
    var proposed = proposal(target, ".different-list", ".recovered-title");
    var calls = new AtomicInteger();
    var storage = new LinkedHashMap<String, byte[]>();
    var repair =
        new RecoveryAnalysis(
            (approved, previous, failure, purpose, shared, attempt) -> proposed,
            (rules, comparison, attempt) -> {
              throw new AssertionError("Connector-only repair");
            },
            (rules, purpose, affected, comparison, attempt) -> {
              int iteration = calls.incrementAndGet();
              assertThat(rules.navigation()).isEqualTo(target.config().navigation());
              assertThat(affected).containsExactly(target.fieldId());
              assertThat(rules.fields().getFirst().connector().selector())
                  .isEqualTo(".recovered-title");
              var values =
                  iteration == 1
                      ? IntStream.range(0, count - 1).mapToObj(index -> "Notice " + index).toList()
                      : IntStream.range(0, count).mapToObj(index -> "Notice " + index).toList();
              return new SourceValidation.RepairCheck(rules, verify(rules, values));
            },
            artifacts(storage));
    var request = request(Purpose.REPAIR_CONNECTOR, List.of(target));
    var result = repair.execute(id(), request, attempt());
    assertThat(calls.get()).isEqualTo(2);
    assertThat(result.status()).isEqualTo("SUCCEEDED");
    assertThat(result.schemaChangeRequired()).isFalse();
    assertThat(result.candidate().schema()).isEqualTo(target.baseline().schema());
    assertThat(result.candidate().sourceConfigs().getFirst().navigation())
        .isEqualTo(target.config().navigation());
    assertThat(result.sourceResults().getFirst().sampleRef()).isNotNull();
    assertThat(storage).hasSize(1);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void sharedRepairAppliesOnlyIfEveryProjectMatches(boolean allMatch) throws Exception {
    var first = target(List.of("One"));
    var second = target(List.of("Two", "Two"));
    var storage = new LinkedHashMap<String, byte[]>();
    var attempts = new AtomicInteger();
    var projects = new ArrayList<String>();
    var repair =
        new RecoveryAnalysis(
            (approved, previous, failure, purpose, shared, attempt) -> {
              assertThat(shared).isTrue();
              attempts.incrementAndGet();
              return proposal(first, ".fixed-list", ".ignored-field");
            },
            (rules, comparison, attempt) -> {
              assertThat(rules.navigation().itemSelector()).isEqualTo(".fixed-list");
              assertThat(rules.fields().getFirst().connector().selector()).isEqualTo(".title");
              String field = rules.fields().getFirst().connector().fieldId();
              projects.add(field);
              return verify(
                  rules,
                  field.equals(first.fieldId())
                      ? List.of("One")
                      : allMatch ? List.of("Two", "Two") : List.of("Two"));
            },
            (rules, purpose, affected, comparison, attempt) -> {
              throw new AssertionError("Shared navigation only");
            },
            artifacts(storage));
    var request = request(Purpose.REPAIR_NAVIGATION, List.of(first, second));
    var processor =
        new AnalysisJobProcessor(
            new ContractJson(),
            new AnalysisJobHandlers(Map.of(Purpose.REPAIR_NAVIGATION, repair::execute)));
    var result =
        processor.execute(
            new Job<>(
                UUID.randomUUID(), NOW.plusSeconds(50).toString(), Duration.ofSeconds(40), request),
            attempt());
    var payload = JsonMapper.shared().readTree(result.body()).path("payload");
    assertThat(payload.path("project_id").isNull()).isTrue();
    assertThat(payload.path("revision").asLong()).isEqualTo(9L);
    assertThat(payload.path("status").asText()).isEqualTo(allMatch ? "SUCCEEDED" : "FAILED");
    assertThat(payload.path("schema_change_required").asBoolean()).isFalse();
    assertThat(attempts.get()).isEqualTo(allMatch ? 1 : 3);
    assertThat(projects).contains(first.fieldId(), second.fieldId());
    assertThat(payload.path("source_results")).hasSize(2);
    if (allMatch) {
      assertThat(payload.at("/candidate/schema").isNull()).isTrue();
      assertThat(payload.at("/candidate/source_configs")).hasSize(2);
    } else {
      assertThat(payload.path("candidate").isNull()).isTrue();
      assertThat(payload.at("/source_results/1/validation_status").asText()).isEqualTo("FAILED");
    }
    for (int i = 0; i < 2; i++) {
      var source = payload.path("source_results").get(i);
      var stored = JsonMapper.shared().readTree(storage.get(source.at("/sample_ref/key").asText()));
      var target = List.of(first, second).get(i);
      assertThat(stored.path("project_id").asText()).isEqualTo(target.baseline().projectId());
      assertThat(stored.path("project_source_id").asText())
          .isEqualTo(target.baseline().projectSourceId());
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"valid", "wrong-owner", "no-sample", "parser-disabled"})
  void validatesApprovedS3EvidenceForZeroDbRecords(String mode) throws Exception {
    var original = target(List.of());
    var storage = new LinkedHashMap<String, byte[]>();
    var artifacts = artifacts(storage);
    var approved = FinalAnalysis.source(original.baseline().schema(), original.config());
    ObjectReference ref = null;
    if (!"no-sample".equals(mode)) {
      var approval = request(Purpose.REPAIR_CONNECTOR, List.of(original));
      ref =
          new ApprovalSamples(artifacts)
              .save(
                  id(),
                  approval,
                  "wrong-owner".equals(mode) ? id() : approval.projectId(),
                  original.baseline().projectSourceId(),
                  verify(approved, List.of("Approved value")).samples(),
                  attempt());
    }
    var target = original.withSample(ref);
    var called = new AtomicInteger();
    var repair =
        new RecoveryAnalysis(
            (rules, previous, failure, purpose, shared, attempt) -> rules,
            (rules, comparison, attempt) -> {
              throw new AssertionError("Connector-only repair");
            },
            (rules, purpose, affected, comparison, attempt) -> {
              called.incrementAndGet();
              var result =
                  "parser-disabled".equals(mode)
                      ? new SourceValidation.Verification(
                          null,
                          List.of(),
                          new SourceValidation.Failure("PARSER_CALL", null, "DOWN"))
                      : verify(rules, List.of("Approved value"));
              return new SourceValidation.RepairCheck(rules, result);
            },
            artifacts);
    var result =
        repair.execute(id(), request(Purpose.REPAIR_CONNECTOR, List.of(target)), attempt());
    if ("valid".equals(mode)) {
      assertThat(result.status()).isEqualTo("SUCCEEDED");
      assertThat(called.get()).isEqualTo(1);
    } else {
      boolean technical = "parser-disabled".equals(mode);
      assertThat(called.get()).isEqualTo(technical ? 1 : 0);
      assertThat(result.status()).isEqualTo("FAILED");
      assertThat(result.candidate()).isNull();
      assertThat(result.sourceResults().getFirst().validationStatus()).isEqualTo("UNVERIFIABLE");
      assertThat(result.error().code())
          .isEqualTo(technical ? "TECHNICAL_FAILURE" : "FIELD_EXTRACTION_FAILED");
    }
  }

  @Test
  void flagsOnlyTheProjectWithObservedSchemaIncompatibility() throws Exception {
    var healthy = target(List.of("One"));
    var original = target(List.of());
    String field = original.fieldId();
    var numeric =
        new Schema(
            List.of(new SchemaField(field, "title", "Title", null, 0, "number", false, null)));
    var old = original.baseline();
    var changed =
        new TestTarget(
            field,
            original.config(),
            new RecoveryBaseline(
                old.projectId(),
                old.projectSourceId(),
                old.schemaVersion(),
                old.connectorRevision(),
                List.of(new LatestRecord(Map.of(field, 1))),
                null,
                numeric,
                old.fieldConnectors()));
    var storage = new LinkedHashMap<String, byte[]>();
    var repair =
        new RecoveryAnalysis(
            (approved, previous, failure, purpose, shared, attempt) ->
                proposal(healthy, ".fixed-list", ".ignored"),
            (rules, comparison, attempt) -> {
              if (rules.fields().getFirst().connector().fieldId().equals(healthy.fieldId())) {
                return verify(rules, List.of("One"));
              }
              var processor =
                  new FieldValueProcessor((code, raw) -> {
                    throw new AssertionError("No parser in fixture");
                  });
              var invalid =
                  processor.process(
                      new FieldExtractor.Result(
                          FieldExtractor.Status.SUCCESS, 1, List.of("Text"), null),
                      null,
                      Type.NUMBER,
                      false);
              var sample =
                  new SourceValidation.Sample(
                      null, List.of(new SourceValidation.FieldObservation(field, invalid)), false);
              return new SourceValidation.Verification(
                  null,
                  List.of(sample),
                  new SourceValidation.Failure(
                      "TYPE_CONVERSION", field, invalid.failure().reason()));
            },
            (rules, purpose, affected, comparison, attempt) -> {
              throw new AssertionError("Shared recovery does not generate an approval candidate");
            },
            artifacts(storage));
    var command = request(Purpose.REPAIR_NAVIGATION, List.of(healthy, changed));
    var processor =
        new AnalysisJobProcessor(
            new ContractJson(),
            new AnalysisJobHandlers(Map.of(Purpose.REPAIR_NAVIGATION, repair::execute)));
    var output =
        processor.execute(
            new Job<>(
                UUID.randomUUID(), NOW.plusSeconds(50).toString(), Duration.ofSeconds(40), command),
            attempt());
    var payload = JsonMapper.shared().readTree(output.body()).path("payload");
    assertThat(payload.path("status").asText()).isEqualTo("FAILED");
    assertThat(payload.path("candidate").isNull()).isTrue();
    assertThat(payload.path("schema_change_required").asBoolean()).isTrue();
    assertThat(payload.at("/source_results/0/error").isNull()).isTrue();
    var failure = payload.at("/source_results/1");
    assertThat(failure.path("project_source_id").asText()).isEqualTo(old.projectSourceId());
    assertThat(failure.at("/error/details/project_id").asText()).isEqualTo(old.projectId());
    assertThat(failure.at("/error/details/reason").asText())
        .isEqualTo("PROJECT_SCHEMA_REVIEW_REQUIRED");
    assertThat(failure.at("/error/details/field_id").asText()).isEqualTo(field);
    assertThat(storage).containsKey(failure.at("/sample_ref/key").asText());
  }

  private static TestTarget target(List<String> previous) {
    String id = id();
    String field = id();
    var schema =
        new Schema(
            List.of(new SchemaField(field, "title", "Title", null, 0, "string", false, null)));
    var config =
        new SourceConfig(id, navigation(".original-list"), 2L, List.of(rule(field, ".title")));
    var baseline =
        new RecoveryBaseline(
            id(),
            id,
            1L,
            2L,
            previous.stream().map(value -> new LatestRecord(Map.of(field, value))).toList(),
            null,
            schema,
            config.fieldConnectors());
    return new TestTarget(field, config, baseline);
  }

  private static SourceCandidate proposal(TestTarget target, String list, String selector) {
    return new SourceCandidate(
        navigation(list),
        List.of(
            new SourceCandidate.Field(
                "Title", Type.STRING, false, "Observed title", rule(target.fieldId(), selector))));
  }

  private static Navigation navigation(String list) {
    return new Navigation(
        URL,
        List.of(),
        new ListAccess(AccessMethod.BROWSER, null),
        list,
        new Pagination(PaginationType.NONE, null, null, null, null, null, null, null));
  }

  private static FieldConnector rule(String field, String selector) {
    return new FieldConnector(
        field,
        Location.LIST,
        selector,
        new FieldConnector.Extract(FieldConnector.ExtractType.TEXT, null),
        null,
        null);
  }

  private static SourceValidation.Verification verify(SourceCandidate rules, List<String> values) {
    String field = rules.fields().getFirst().connector().fieldId();
    var processor =
        new FieldValueProcessor((code, raw) -> {
          throw new AssertionError("No parser in this fixture");
        });
    return new SourceValidation.Verification(
        rules.navigation(),
        values.stream()
            .map(value ->
                new SourceValidation.Sample(
                    null,
                    List.of(
                        new SourceValidation.FieldObservation(
                            field,
                            processor.process(
                                new FieldExtractor.Result(
                                    FieldExtractor.Status.SUCCESS, 1, List.of(value), null),
                                null,
                                Type.STRING,
                                false))),
                    true))
            .toList(),
        null);
  }

  private static AnalysisExecute request(Purpose purpose, List<TestTarget> targets) {
    var first = targets.getFirst();
    boolean shared = purpose == Purpose.REPAIR_NAVIGATION;
    String project = shared ? null : first.baseline().projectId();
    var current =
        new Candidate(
            shared ? null : first.baseline().schema(),
            targets.stream().map(TestTarget::config).toList(),
            List.of(),
            List.of());
    var failure =
        new FailureContext(
            id(),
            shared ? "SOURCE" : "PROJECT_SOURCE",
            id(),
            project,
            shared ? null : first.baseline().projectSourceId(),
            shared ? List.of() : List.of(first.fieldId()),
            new MessageError(
                "FIELD_EXTRACTION_FAILED", "EXTRACTION", "Observed issue", Map.of(), null, null));
    return new AnalysisExecute(
        id(),
        project,
        purpose.name(),
        9L,
        null,
        40,
        null,
        current,
        targets.stream().map(TestTarget::baseline).toList(),
        failure,
        null);
  }

  private static AnalysisArtifacts artifacts(Map<String, byte[]> storage) {
    return new AnalysisArtifacts(
        "test-bucket", storage::get, (key, mime, bytes) -> storage.put(key, bytes));
  }

  private static AttemptContext attempt() {
    var attempt = mock(AttemptContext.class);
    when(attempt.id()).thenReturn(UUID.randomUUID());
    when(attempt.now()).thenReturn(NOW);
    when(attempt.workDeadline()).thenReturn(NOW.plusSeconds(40));
    return attempt;
  }

  private static String id() {
    return UUID.randomUUID().toString();
  }

  private record TestTarget(String fieldId, SourceConfig config, RecoveryBaseline baseline) {
    TestTarget withSample(ObjectReference reference) {
      return new TestTarget(
          fieldId,
          config,
          new RecoveryBaseline(
              baseline.projectId(),
              baseline.projectSourceId(),
              baseline.schemaVersion(),
              baseline.connectorRevision(),
              baseline.latestRecords(),
              reference,
              baseline.schema(),
              baseline.fieldConnectors()));
    }
  }
}
