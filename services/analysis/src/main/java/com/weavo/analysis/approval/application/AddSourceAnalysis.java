package com.weavo.analysis.approval.application;

import com.weavo.analysis.job.infrastructure.messaging.Messages.AnalysisCompleted;
import com.weavo.analysis.job.infrastructure.messaging.Messages.AnalysisExecute;
import com.weavo.analysis.job.infrastructure.messaging.Messages.AnalysisSourceResult;
import com.weavo.analysis.job.infrastructure.messaging.Messages.Candidate;
import com.weavo.analysis.job.infrastructure.messaging.Messages.SchemaField;
import com.weavo.analysis.job.infrastructure.messaging.Messages.SourceConfig;
import com.weavo.analysis.joint.application.JointAnalysis;
import com.weavo.analysis.joint.application.JointRecommender;
import com.weavo.analysis.source.application.SourceCandidate;
import com.weavo.analysis.source.application.SourceCandidateGenerator.Unavailable;
import com.weavo.analysis.source.application.SourceValidation;
import com.weavo.siteaccess.WorkBudget;
import com.weavo.siteaccess.rule.FieldConnector;
import com.weavo.siteaccess.rule.FieldConnector.Location;
import com.weavo.siteaccess.rule.FieldConnector.Parser;
import com.weavo.worker.application.AttemptContext;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Fits a newly discovered source into the schema already selected by Control. */
public final class AddSourceAnalysis {
  private final JointAnalysis.Discovery discovery;
  private final JointRecommender recommender;
  private final FinalAnalysis finalAnalysis;

  public AddSourceAnalysis(
      JointAnalysis.Discovery discovery,
      JointRecommender recommender,
      FinalAnalysis finalAnalysis) {
    this.discovery = discovery;
    this.recommender = recommender;
    this.finalAnalysis = finalAnalysis;
  }

  public AnalysisCompleted execute(String jobId, AnalysisExecute request, AttemptContext attempt)
      throws InterruptedException {
    var base = request.currentCandidate();
    var fields = base.schema().fields();
    if (fields.isEmpty()
        || fields.stream().map(SchemaField::fieldId).distinct().count() != fields.size()
        || fields.stream().map(SchemaField::apiName).distinct().count() != fields.size()) {
      return FinalAnalysis.technical(request, attempt, "CANDIDATE", "INVALID_APPROVED_SCHEMA");
    }
    String purpose = context(request.collectionPurpose(), fields);
    var budget =
        new WorkBudget(
            attempt.workDeadline(), attempt::isCancellationRequested, attempt::requireWorkAllowed);
    Map<String, SourceConfig> configs = new LinkedHashMap<>();
    base.sourceConfigs().forEach(config -> configs.put(config.projectSourceId(), config));
    Map<String, AnalysisSourceResult> results = new LinkedHashMap<>();
    for (var target : request.sources()) {
      budget.check();
      String id = target.projectSourceId();
      if (base.excludedProjectSourceIds().contains(id)) {
        continue;
      }
      SourceValidation.Failure failure;
      try {
        var discovered = discovery.analyze(target.url(), purpose, attempt);
        failure = discovered.failure();
        if (failure == null) {
          var connectors = map(id, fields, purpose, discovered, budget);
          var existing = configs.get(id);
          long revision = existing == null ? 1L : existing.connectorRevision();
          configs.put(
              id, new SourceConfig(id, discovered.candidate().navigation(), revision, connectors));
          continue;
        }
      } catch (Unavailable error) {
        failure = new SourceValidation.Failure("LLM_CALL", null, error.getMessage());
      } catch (InvalidMapping error) {
        failure = error.failure;
      }
      results.put(id, FinalAnalysis.failed(id, failure, null, null));
    }
    var candidate =
        new Candidate(
            base.schema(),
            List.copyOf(configs.values()),
            base.excludedProjectSourceIds(),
            base.candidateMappings());
    return finalAnalysis.verifyCandidate(
        jobId, request, attempt, candidate, null, Map.of(), results);
  }

  private List<FieldConnector> map(
      String source,
      List<SchemaField> fields,
      String purpose,
      SourceValidation.Result discovered,
      WorkBudget budget) {
    Map<String, SourceCandidate.Field> observed = new LinkedHashMap<>();
    for (var field : discovered.candidate().fields()) {
      if (observed.putIfAbsent(field.connector().fieldId(), field) != null) {
        throw invalid(null, "DUPLICATE_OBSERVED_FIELD");
      }
    }
    var input =
        observed.values().stream()
            .map(field -> {
              String key = field.connector().fieldId();
              String reason =
                  field.connector().location() == Location.ABSENT
                      ? "Explicitly absent on this source. " + field.reason()
                      : field.reason();
              return new JointRecommender.ObservedField(
                  key,
                  field.name(),
                  field.type(),
                  reason,
                  discovered.samples().stream().map(row -> row.get(key)).toList());
            })
            .toList();
    var proposals =
        recommender.recommend(
            new JointRecommender.Input(
                purpose, fields, List.of(new JointRecommender.Source(source, input))),
            budget);
    budget.check();
    var approved = fields.stream().map(SchemaField::fieldId).collect(Collectors.toSet());
    Map<String, JointRecommender.Mapping> mappings = new HashMap<>();
    Map<String, Integer> uses = new HashMap<>();
    for (var proposal : proposals) {
      String field = proposal.existingFieldId();
      if (!approved.contains(field) || proposal.mappings().size() != 1) {
        throw invalid(null, "INVALID_EXISTING_FIELD_MAPPING");
      }
      var mapping = proposal.mappings().getFirst();
      if (!source.equals(mapping.projectSourceId())
          || !observed.containsKey(mapping.candidateKey())
          || mappings.putIfAbsent(field, mapping) != null) {
        throw invalid(field, "INVALID_EXISTING_FIELD_MAPPING");
      }
      uses.merge(mapping.candidateKey(), 1, Integer::sum);
    }
    return fields.stream()
        .map(field -> {
          String id = field.fieldId();
          var mapping = mappings.get(id);
          if (mapping == null) {
            throw invalid(id, "NO_EXISTING_FIELD_MAPPING");
          }
          var connector = observed.get(mapping.candidateKey()).connector();
          if (connector.location() == Location.ABSENT) {
            if (!Boolean.TRUE.equals(field.nullable()) || mapping.parserCode() != null) {
              throw invalid(id, "INVALID_ABSENT_FIELD");
            }
            return new FieldConnector(id, Location.ABSENT, null, null, null, null);
          }
          if (uses.get(mapping.candidateKey()) > 1 && mapping.parserCode() == null) {
            throw invalid(id, "AMBIGUOUS_EXISTING_FIELD_MAPPING");
          }
          var parser =
              mapping.parserCode() == null ? connector.parser() : new Parser(mapping.parserCode());
          return new FieldConnector(
              id,
              connector.location(),
              connector.selector(),
              connector.extract(),
              parser,
              connector.detailNavigation());
        })
        .toList();
  }

  private static String context(String purpose, List<SchemaField> fields) {
    String requested =
        fields.stream()
            .map(field ->
                "%s (%s, %s, %s)"
                    .formatted(
                        field.apiName(),
                        field.displayName(),
                        field.type(),
                        Boolean.TRUE.equals(field.nullable()) ? "optional" : "required"))
            .collect(Collectors.joining(", "));
    String instructions =
        "Match the existing fields: "
            + requested
            + ". Include an ABSENT observation for an optional field only if it is absent on the source.";
    return purpose == null ? instructions : purpose + "\n" + instructions;
  }

  private static InvalidMapping invalid(String field, String reason) {
    return new InvalidMapping(new SourceValidation.Failure("CANDIDATE", field, reason));
  }

  private static final class InvalidMapping extends RuntimeException {
    private final SourceValidation.Failure failure;

    InvalidMapping(SourceValidation.Failure failure) {
      super(failure.reason());
      this.failure = failure;
    }
  }
}
