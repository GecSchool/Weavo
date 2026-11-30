package com.weavo.analysis.source.application;

import com.weavo.extraction.FieldValueProcessor;
import com.weavo.extraction.JavaFieldParser;
import com.weavo.siteaccess.SiteAccess;
import com.weavo.siteaccess.WorkBudget;
import com.weavo.worker.application.AttemptContext;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** Discovers one source within the parent attempt and delegates Java execution to its executor. */
public final class SourceDiscovery {
  private final SiteAccess sites;
  private final SourceCandidateGenerator generator;
  private final ParserExecutor parser;

  public SourceDiscovery(
      SiteAccess sites, SourceCandidateGenerator generator, ParserExecutor parser) {
    this.sites = sites;
    this.generator = generator;
    this.parser = parser;
  }

  public SourceValidation.Result analyze(String url, String purpose, AttemptContext attempt)
      throws InterruptedException {
    var budget = budget(attempt);
    return analyzer(budget).analyze(url, purpose, budget);
  }

  public SourceValidation.Verification verify(SourceCandidate candidate, AttemptContext attempt) {
    var budget = budget(attempt);
    return analyzer(budget).verify(candidate, budget);
  }

  public SourceValidation.Verification verifyNavigationRepair(
      SourceCandidate candidate,
      Function<SourceValidation.Sample, SourceValidation.RecoveryMatch> comparison,
      AttemptContext attempt) {
    var budget = budget(attempt);
    return analyzer(budget).verifyNavigationRepair(candidate, comparison, budget);
  }

  public SourceCandidate proposeRepair(
      SourceCandidate approved,
      SourceCandidate previous,
      SourceValidation.Failure failure,
      String purpose,
      boolean sharedNavigation,
      AttemptContext attempt)
      throws InterruptedException {
    var budget = budget(attempt);
    return analyzer(budget)
        .proposeRepair(approved, previous, failure, purpose, sharedNavigation, budget);
  }

  public SourceValidation.RepairCheck verifyRepair(
      SourceCandidate candidate,
      String purpose,
      Set<String> repairedFields,
      Function<SourceValidation.Sample, SourceValidation.RecoveryMatch> comparison,
      AttemptContext attempt) {
    var budget = budget(attempt);
    return analyzer(budget).verifyRepair(candidate, budget, purpose, repairedFields, comparison);
  }

  private SourceAnalyzer analyzer(WorkBudget budget) {
    var fields = new FieldValueProcessor((code, values) -> parser.parse(code, values, budget));
    return new SourceAnalyzer(sites, fields, generator);
  }

  private static WorkBudget budget(AttemptContext attempt) {
    return new WorkBudget(
        attempt.workDeadline(), attempt::isCancellationRequested, attempt::requireWorkAllowed);
  }

  @FunctionalInterface
  public interface ParserExecutor {
    JavaFieldParser.Result parse(String code, List<String> values, WorkBudget budget);
  }
}
