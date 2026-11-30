package com.weavo.analysis.source.application;

import com.weavo.extraction.FieldValueProcessor;
import com.weavo.siteaccess.SiteAccessException;
import com.weavo.siteaccess.rule.Navigation;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;

/** Results and evidence produced when checking source navigation and extracted values. */
public final class SourceValidation {
  private SourceValidation() {}

  static Failure accessFailure(SiteAccessException error) {
    if (error.kind() == SiteAccessException.Kind.CANCELLED) {
      throw new CancellationException("Source analysis was cancelled");
    }
    String stage =
        switch (error.kind()) {
          case WORK_LIMIT -> "TIME_LIMIT";
          case LIST_CHANGED -> "DETAIL_RETURN";
          default -> "ACCESS";
        };
    return new Failure(stage, null, error.kind().name());
  }

  static InvalidCandidate invalid(String stage, String field, String reason) {
    return new InvalidCandidate(new Failure(stage, field, reason));
  }

  static final class InvalidCandidate extends RuntimeException {
    private final Failure failure;

    InvalidCandidate(Failure failure) {
      super(failure.reason());
      this.failure = failure;
    }

    Failure failure() {
      return failure;
    }
  }

  public enum RecoveryMatch {
    UNMATCHED,
    MATCHED,
    COMPLETE
  }

  public record FieldObservation(String fieldId, FieldValueProcessor.Result result) {}

  public record Sample(String sourceUrl, List<FieldObservation> fields, boolean complete) {}

  public record Verification(Navigation navigation, List<Sample> samples, Failure failure) {}

  public record RepairCheck(SourceCandidate candidate, Verification verification) {}

  public record Failure(String stage, String candidateKey, String reason) {}

  public record Result(
      SourceCandidate candidate, List<Map<String, Object>> samples, Failure failure) {}
}
