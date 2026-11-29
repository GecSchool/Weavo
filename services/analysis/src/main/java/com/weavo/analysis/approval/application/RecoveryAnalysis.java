package com.weavo.analysis.approval.application;

import com.weavo.analysis.job.infrastructure.messaging.Messages.AnalysisCompleted;
import com.weavo.analysis.job.infrastructure.messaging.Messages.AnalysisExecute;
import com.weavo.analysis.job.infrastructure.messaging.Messages.AnalysisSourceResult;
import com.weavo.analysis.job.infrastructure.messaging.Messages.Candidate;
import com.weavo.analysis.job.infrastructure.messaging.Messages.MessageError;
import com.weavo.analysis.job.infrastructure.messaging.Messages.ObjectReference;
import com.weavo.analysis.job.infrastructure.messaging.Messages.RecoveryBaseline;
import com.weavo.analysis.job.infrastructure.messaging.Messages.Schema;
import com.weavo.analysis.job.infrastructure.messaging.Messages.SchemaField;
import com.weavo.analysis.job.infrastructure.messaging.Messages.SourceConfig;
import com.weavo.analysis.joint.application.AnalysisArtifacts;
import com.weavo.analysis.source.application.SourceAnalyzer;
import com.weavo.analysis.source.application.SourceCandidate;
import com.weavo.analysis.source.application.SourceCandidateGenerator.Unavailable;
import com.weavo.extraction.FieldValueConverter;
import com.weavo.extraction.FieldValueConverter.Type;
import com.weavo.siteaccess.SiteAccessException;
import com.weavo.siteaccess.rule.Navigation;
import com.weavo.siteaccess.rule.Navigation.AccessMethod;
import com.weavo.siteaccess.rule.Navigation.ListAccess;
import com.weavo.worker.application.AttemptContext;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.Function;
import java.util.stream.Collectors;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import tools.jackson.core.JacksonException;

/** Proposes bounded repairs and verifies them against each affected project's own baseline. */
public final class RecoveryAnalysis {
  private static final int ATTEMPT_LIMIT = 3;
  private static final String STAGE = "RECOVERY_VALIDATION";

  private final Proposal proposal;
  private final NavigationCheck verification;
  private final ConnectorCheck connectorCheck;
  private final RecoveryEvidence evidence;
  private final ApprovalSamples samples;

  public RecoveryAnalysis(
      Proposal proposal,
      NavigationCheck verification,
      ConnectorCheck connectorCheck,
      AnalysisArtifacts artifacts) {
    this.proposal = proposal;
    this.verification = verification;
    this.connectorCheck = connectorCheck;
    this.evidence = new RecoveryEvidence(artifacts);
    this.samples = new ApprovalSamples(artifacts);
  }

  public AnalysisCompleted execute(String jobId, AnalysisExecute request, AttemptContext attempt)
      throws InterruptedException {
    boolean shared = "REPAIR_NAVIGATION".equals(request.purpose());
    var current = request.currentCandidate();
    var currentConfigs =
        current.sourceConfigs().stream()
            .collect(Collectors.toMap(SourceConfig::projectSourceId, Function.identity()));
    var targets = new ArrayList<Target>();
    var unavailable = new LinkedHashMap<String, AnalysisSourceResult>();
    for (var baseline : request.recoveryBaselines()) {
      try {
        var config = currentConfigs.get(baseline.projectSourceId());
        if (config == null
            || !baseline.connectorRevision().equals(config.connectorRevision())
            || (!shared && !shape(baseline.schema()).equals(shape(current.schema())))) {
          throw new RecoveryEvidence.Invalid("INCONSISTENT_APPROVED_RECOVERY_RULES");
        }
        var known =
            new SourceConfig(
                baseline.projectSourceId(),
                config.navigation(),
                baseline.connectorRevision(),
                baseline.fieldConnectors());
        targets.add(
            new Target(
                baseline,
                FinalAnalysis.source(baseline.schema(), known),
                evidence.baseline(baseline, attempt)));
      } catch (SiteAccessException error) {
        if (error.kind() == SiteAccessException.Kind.CANCELLED) {
          throw new CancellationException("The recovery attempt was cancelled");
        }
        unavailable.put(
            baseline.projectSourceId(),
            unverified(baseline.projectSourceId(), "BASELINE_READ_TIMEOUT", true));
      } catch (IllegalArgumentException | JacksonException error) {
        String reason =
            error instanceof RecoveryEvidence.Invalid
                ? error.getMessage()
                : "INVALID_RECOVERY_BASELINE";
        unavailable.put(
            baseline.projectSourceId(), unverified(baseline.projectSourceId(), reason, false));
      } catch (NoSuchKeyException error) {
        unavailable.put(
            baseline.projectSourceId(),
            unverified(baseline.projectSourceId(), "APPROVED_SAMPLE_MISSING", false));
      } catch (SdkException error) {
        unavailable.put(
            baseline.projectSourceId(),
            unverified(baseline.projectSourceId(), "BASELINE_STORAGE_READ_FAILED", true));
      }
    }
    if (!unavailable.isEmpty()) {
      return unavailable(request, attempt, unavailable);
    }

    var anchor = targets.getFirst().approved();
    var failureContext = request.failureContext();
    var fieldIds = failureContext.fieldIds();
    var affected =
        fieldIds == null || fieldIds.isEmpty()
            ? anchor.fields().stream()
                .map(field -> field.connector().fieldId())
                .collect(Collectors.toUnmodifiableSet())
            : Set.copyOf(fieldIds);
    String purpose = request.collectionPurpose();
    var previous = anchor;
    var failure =
        new SourceAnalyzer.Failure(
            failureContext.error().stage(),
            affected.size() == 1 ? affected.iterator().next() : null,
            failureContext.error().code());
    List<Checked> last = List.of();
    List<Checked> schemaProposal = List.of();
    for (int index = 0; index < ATTEMPT_LIMIT; index++) {
      try {
        var proposed = proposal.propose(anchor, previous, failure, purpose, shared, attempt);
        if (proposed == null) {
          break;
        }
        previous = proposed;
        last = new ArrayList<>();
        for (var target : targets) {
          var checked = check(target, proposed, shared, affected, attempt);
          var observed = checked.failure();
          if (observed != null
              && "ACCESS".equals(observed.stage())
              && isAccessBlocked(observed.reason())) {
            return accessBlocked(request, attempt, observed.reason());
          }
          last.add(checked);
        }
        if (last.stream().allMatch(Checked::accepted)) {
          return result(jobId, request, attempt, last, true, false);
        }
        if (!shared && "SCHEMA_CHANGE_REQUIRED".equals(last.getFirst().failure().reason())) {
          schemaProposal = List.copyOf(last);
        }
        failure =
            last.stream()
                .filter(checked -> !checked.accepted())
                .findFirst()
                .orElseThrow()
                .failure();
        if (last.stream().anyMatch(checked -> technical(checked.failure()))) {
          break;
        }
      } catch (Unavailable error) {
        return unavailable(
            request, attempt, everyTarget(request, "REPAIR_MODEL_UNAVAILABLE", true));
      } catch (IllegalArgumentException error) {
        failure = new SourceAnalyzer.Failure(STAGE, null, "INVALID_RECOVERY_PROPOSAL");
      } catch (SiteAccessException error) {
        if (error.kind() == SiteAccessException.Kind.CANCELLED) {
          throw new CancellationException("The recovery attempt was cancelled");
        }
        String reason = error.kind().name();
        if (isAccessBlocked(reason)) {
          return accessBlocked(request, attempt, reason);
        }
        return unavailable(request, attempt, everyTarget(request, reason, true));
      }
    }
    if (!schemaProposal.isEmpty()
        && last.stream().noneMatch(checked -> technical(checked.failure()))) {
      return result(jobId, request, attempt, schemaProposal, false, true);
    }
    if (last.isEmpty()) {
      return unavailable(request, attempt, everyTarget(request, "NO_RECOVERY_PROPOSAL", false));
    }
    return result(jobId, request, attempt, last, false, false);
  }

  private Checked check(
      Target target,
      SourceCandidate proposed,
      boolean shared,
      Set<String> affected,
      AttemptContext attempt)
      throws InterruptedException {
    var approved = target.approved();
    try {
      if (!Navigation.normalizedListUrl(approved.navigation().listUrl())
          .equals(Navigation.normalizedListUrl(proposed.navigation().listUrl()))) {
        return invalid(target, "REPAIR_CHANGED_LIST_URL");
      }
      SourceCandidate candidate;
      SourceAnalyzer.Verification checked;
      Schema changed = null;
      var comparison = RecoveryEvidence.comparison(target.history(), target.baseline().schema());
      if (shared) {
        candidate = new SourceCandidate(proposed.navigation(), approved.fields());
        checked = verification.verify(candidate, comparison, attempt);
      } else {
        var byId =
            proposed.fields().stream()
                .collect(
                    Collectors.toMap(field -> field.connector().fieldId(), Function.identity()));
        var approvedIds =
            approved.fields().stream()
                .map(field -> field.connector().fieldId())
                .collect(Collectors.toSet());
        if (!approvedIds.containsAll(affected)
            || !approvedIds.containsAll(byId.keySet())
            || !byId.keySet().containsAll(affected)) {
          return invalid(target, "REPAIR_FIELD_MAPPING_UNCLEAR");
        }
        var repaired =
            approved.fields().stream()
                .map(field ->
                    affected.contains(field.connector().fieldId())
                        ? byId.get(field.connector().fieldId())
                        : field)
                .toList();
        candidate = new SourceCandidate(approved.navigation(), repaired);
        changed = changedSchema(target.baseline().schema(), candidate);
        if (changed != null) {
          comparison = sample -> SourceAnalyzer.RecoveryMatch.COMPLETE;
        }
        var outcome =
            connectorCheck.verify(
                candidate,
                repairPurpose(target.baseline().schema()),
                affected,
                comparison,
                attempt);
        if (outcome.candidate() != null) {
          candidate = outcome.candidate();
        }
        checked = outcome.verification();
        if (checked.failure() == null
            && approved.navigation().listAccess().method() == AccessMethod.HTTP
            && (checked.navigation() == null
                || checked.navigation().listAccess().method() != AccessMethod.HTTP)) {
          return invalid(target, "APPROVED_HTTP_RULE_NOT_VERIFIED");
        }
      }
      var failure = checked.failure();
      if (failure == null && (checked.navigation() == null || checked.samples().isEmpty())) {
        failure = new SourceAnalyzer.Failure(STAGE, null, "RECOVERY_SAMPLE_MISSING");
      }
      if (failure == null && changed != null) {
        boolean incompatible =
            cannotUseApprovedSchema(target.baseline().schema(), checked.samples());
        failure =
            new SourceAnalyzer.Failure(
                STAGE, null, incompatible ? "SCHEMA_CHANGE_REQUIRED" : "SCHEMA_CHANGE_NOT_PROVEN");
      }
      if (failure == null
          && !RecoveryEvidence.matches(
              target.history(), target.baseline().schema(), checked.samples())) {
        failure = new SourceAnalyzer.Failure(STAGE, null, "RECOVERY_VALUES_MISMATCH");
      }
      return new Checked(target, candidate, checked, changed, failure);
    } catch (IllegalArgumentException error) {
      return invalid(target, "INVALID_RECOVERY_CANDIDATE");
    }
  }

  private static Checked invalid(Target target, String reason) {
    var error = new SourceAnalyzer.Failure(STAGE, null, reason);
    return new Checked(
        target,
        target.approved(),
        new SourceAnalyzer.Verification(null, List.of(), error),
        null,
        error);
  }

  private static Map<String, FieldShape> shape(Schema schema) {
    return schema == null
        ? Map.of()
        : schema.fields().stream()
            .collect(
                Collectors.toMap(
                    SchemaField::fieldId, field -> new FieldShape(field.type(), field.nullable())));
  }

  private static String repairPurpose(Schema schema) {
    return schema.fields().stream()
        .map(field -> "%s (%s)".formatted(field.apiName(), field.type()))
        .collect(Collectors.joining(", ", "Verify the approved schema fields: ", ""));
  }

  private static boolean cannotUseApprovedSchema(
      Schema schema, List<SourceAnalyzer.Sample> samples) {
    var approved =
        schema.fields().stream()
            .collect(Collectors.toMap(SchemaField::fieldId, Function.identity()));
    return samples.stream()
        .filter(SourceAnalyzer.Sample::complete)
        .flatMap(row -> row.fields().stream())
        .anyMatch(field -> {
          var definition = approved.get(field.fieldId());
          var type = Type.valueOf(definition.type().toUpperCase(Locale.ROOT));
          return FieldValueConverter.convert(
                      Objects.toString(field.result().value(), null), type, definition.nullable())
                  .failure()
              != null;
        });
  }

  private static Schema changedSchema(Schema schema, SourceCandidate candidate) {
    var fields =
        candidate.fields().stream()
            .collect(Collectors.toMap(field -> field.connector().fieldId(), Function.identity()));
    var revised =
        schema.fields().stream()
            .map(field -> {
              var proposed = fields.get(field.fieldId());
              return new SchemaField(
                  field.fieldId(),
                  field.apiName(),
                  field.displayName(),
                  field.description(),
                  field.displayOrder(),
                  proposed.type().name().toLowerCase(Locale.ROOT),
                  proposed.nullable(),
                  field.recommendationReason());
            })
            .toList();
    return revised.equals(schema.fields()) ? null : new Schema(revised);
  }

  private AnalysisCompleted result(
      String jobId,
      AnalysisExecute request,
      AttemptContext attempt,
      List<Checked> checks,
      boolean passed,
      boolean schemaChange)
      throws InterruptedException {
    var results = new ArrayList<AnalysisSourceResult>();
    var configs = new ArrayList<SourceConfig>();
    boolean shared = "REPAIR_NAVIGATION".equals(request.purpose());
    Navigation sharedNavigation = shared && passed ? sharedNavigation(checks) : null;
    boolean projectReviewRequired = false;
    for (var checked : checks) {
      var baseline = checked.target().baseline();
      String id = baseline.projectSourceId();
      ObjectReference ref =
          technical(checked.failure())
              ? null
              : samples.save(
                  jobId, request, baseline.projectId(), id, checked.check().samples(), attempt);
      if (shared && needsProjectSchemaReview(checked)) {
        projectReviewRequired = true;
        var error = FinalAnalysis.failed(id, checked.failure(), ref, null).error();
        var details = new LinkedHashMap<>(error.details());
        details.put("reason", "PROJECT_SCHEMA_REVIEW_REQUIRED");
        details.put("observed_reason", checked.failure().reason());
        details.put("project_id", baseline.projectId());
        results.add(
            new AnalysisSourceResult(
                id,
                "FAILED",
                "FAILED",
                ref,
                new MessageError(
                    error.code(),
                    error.stage(),
                    "별도 프로젝트 분석이 필요합니다.",
                    Map.copyOf(details),
                    error.retryable(),
                    error.failureEvidence()),
                null));
      } else if (checked.accepted() || (schemaChange && ref != null)) {
        results.add(new AnalysisSourceResult(id, "SUCCEEDED", "PASSED", ref, null, null));
        if (shared && !passed) {
          continue;
        }
        var rule = shared ? sharedNavigation : checked.target().approved().navigation();
        configs.add(
            new SourceConfig(
                id,
                rule,
                baseline.connectorRevision(),
                checked.candidate().fields().stream()
                    .map(SourceCandidate.Field::connector)
                    .toList()));
      } else {
        results.add(FinalAnalysis.failed(id, checked.failure(), ref, null));
      }
    }
    var base = request.currentCandidate();
    var candidate =
        passed || schemaChange
            ? new Candidate(
                schemaChange ? checks.getFirst().changedSchema() : base.schema(),
                List.copyOf(configs),
                base.excludedProjectSourceIds(),
                base.candidateMappings())
            : null;
    String status = passed || schemaChange ? "SUCCEEDED" : "FAILED";
    var errors =
        results.stream().map(AnalysisSourceResult::error).filter(Objects::nonNull).toList();
    var error =
        status.equals("FAILED")
            ? errors.stream()
                .filter(problem -> problem.code().equals("TECHNICAL_FAILURE"))
                .findFirst()
                .orElseGet(errors::getFirst)
            : null;
    return completed(
        request, attempt, status, schemaChange || projectReviewRequired, candidate, results, error);
  }

  private static boolean needsProjectSchemaReview(Checked checked) {
    var failure = checked.failure();
    return failure != null
        && "TYPE_CONVERSION".equals(failure.stage())
        && checked.check().samples().stream()
            .flatMap(sample -> sample.fields().stream())
            .anyMatch(field ->
                field.fieldId().equals(failure.candidateKey())
                    && field.result().failure() != null
                    && field.result().failure().stage()
                        == com.weavo.extraction.FieldValueProcessor.Stage.TYPE_CONVERSION);
  }

  private static Navigation sharedNavigation(List<Checked> checks) {
    var selected = checks.getFirst().check().navigation();
    if (checks.stream()
        .allMatch(checked -> selected.hasSameSourceAs(checked.check().navigation()))) {
      return selected;
    }
    var browserRule = checks.getFirst().candidate().navigation();
    return new Navigation(
        browserRule.listUrl(),
        browserRule.initialActions(),
        new ListAccess(AccessMethod.BROWSER, browserRule.listAccess().waitSelector()),
        browserRule.itemSelector(),
        browserRule.pagination());
  }

  private static boolean isAccessBlocked(String reason) {
    return "ACCESS_BLOCKED".equals(reason)
        || "ROBOTS_DENIED".equals(reason)
        || "INVALID_URL".equals(reason);
  }

  private static AnalysisCompleted accessBlocked(
      AnalysisExecute request, AttemptContext attempt, String reason) {
    var error =
        new MessageError(
            "ACCESS_BLOCKED", "ACCESS", "출처의 접근이 차단되었습니다.", Map.of("reason", reason), false, null);
    var results =
        request.recoveryBaselines().stream()
            .map(target ->
                new AnalysisSourceResult(
                    target.projectSourceId(), "FAILED", "UNVERIFIABLE", null, error, null))
            .toList();
    return completed(request, attempt, "FAILED", false, null, results, error);
  }

  private static boolean technical(SourceAnalyzer.Failure failure) {
    return failure != null
        && failure.stage() != null
        && Set.of("PARSER_CALL", "LLM_CALL", "TIME_LIMIT").contains(failure.stage());
  }

  private static AnalysisSourceResult unverified(String id, String reason, boolean technical) {
    var error =
        new MessageError(
            technical ? "TECHNICAL_FAILURE" : "FIELD_EXTRACTION_FAILED",
            STAGE,
            "복구 기준을 검증하지 못했습니다.",
            Map.of("reason", reason),
            technical,
            null);
    return new AnalysisSourceResult(id, "FAILED", "UNVERIFIABLE", null, error, null);
  }

  private static Map<String, AnalysisSourceResult> everyTarget(
      AnalysisExecute request, String reason, boolean technical) {
    return request.recoveryBaselines().stream()
        .collect(
            Collectors.toMap(
                RecoveryBaseline::projectSourceId,
                baseline -> unverified(baseline.projectSourceId(), reason, technical)));
  }

  private static AnalysisCompleted unavailable(
      AnalysisExecute request, AttemptContext attempt, Map<String, AnalysisSourceResult> failures) {
    var first = failures.values().iterator().next().error();
    var all =
        request.recoveryBaselines().stream()
            .map(baseline ->
                failures.getOrDefault(
                    baseline.projectSourceId(),
                    unverified(baseline.projectSourceId(), "SHARED_BASELINE_UNAVAILABLE", false)))
            .toList();
    return completed(request, attempt, "FAILED", false, null, all, first);
  }

  private static AnalysisCompleted completed(
      AnalysisExecute request,
      AttemptContext attempt,
      String status,
      boolean schemaChange,
      Candidate candidate,
      List<AnalysisSourceResult> results,
      MessageError error) {
    return new AnalysisCompleted(
        attempt.id().toString(),
        request.analysisId(),
        request.projectId(),
        request.purpose(),
        request.revision(),
        status,
        schemaChange,
        candidate,
        null,
        results,
        error);
  }

  private record Target(
      RecoveryBaseline baseline, SourceCandidate approved, List<Map<String, Object>> history) {}

  private record FieldShape(String type, boolean nullable) {}

  private record Checked(
      Target target,
      SourceCandidate candidate,
      SourceAnalyzer.Verification check,
      Schema changedSchema,
      SourceAnalyzer.Failure failure) {
    boolean accepted() {
      return failure == null;
    }
  }

  @FunctionalInterface
  public interface Proposal {
    SourceCandidate propose(
        SourceCandidate approved,
        SourceCandidate previous,
        SourceAnalyzer.Failure failure,
        String purpose,
        boolean shared,
        AttemptContext attempt)
        throws InterruptedException;
  }

  @FunctionalInterface
  public interface NavigationCheck {
    SourceAnalyzer.Verification verify(
        SourceCandidate candidate,
        Function<SourceAnalyzer.Sample, SourceAnalyzer.RecoveryMatch> comparison,
        AttemptContext attempt)
        throws InterruptedException;
  }

  @FunctionalInterface
  public interface ConnectorCheck {
    SourceAnalyzer.RepairCheck verify(
        SourceCandidate candidate,
        String purpose,
        Set<String> affected,
        Function<SourceAnalyzer.Sample, SourceAnalyzer.RecoveryMatch> comparison,
        AttemptContext attempt)
        throws InterruptedException;
  }
}
