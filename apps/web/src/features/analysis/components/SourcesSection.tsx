import { analysisIssueText } from "../model/analysisFeedback";
import type { ProjectSource } from "@/features/projects/types/projectApi";
import { Badge } from "@/shared/components/ui/Badge";
import { Button } from "@/shared/components/ui/Button";
import { sourceName, toggleExcludedSource } from "../model/analysisReviewData";
import {
  analysisSourceReview,
  type SourceRetryStatus,
} from "../model/analysisSourceReview";
import type { AnalysisSnapshot, CandidateChanges } from "../types/analysis";
import { heading, muted } from "./reviewStyles";
import { SourceName } from "./SourceName";

type SourcesProps = {
  snapshot: AnalysisSnapshot;
  sources: ProjectSource[];
  retries: SourceRetryStatus[];
  disabled: boolean;
  removalIds?: string[];
  pendingExclusions?: string[];
  onRetry: (source: string) => void;
  onSave: (change: CandidateChanges) => void;
};

export function SourcesSection({
  snapshot,
  sources,
  retries,
  disabled,
  removalIds = [],
  pendingExclusions,
  onRetry,
  onSave,
}: SourcesProps) {
  const { candidate, excluded, pendingRetries, rows } = analysisSourceReview(
    snapshot,
    retries,
    disabled,
    removalIds,
  );
  return (
    <section className="grid gap-4">
      <h2 className={heading}>Sources</h2>
      <p className={muted}>
        Review which sources are included and check any failures.
      </p>
      {snapshot.sources.length === 0 && (
        <p className={muted}>Source results are unavailable.</p>
      )}
      {pendingRetries.map((retry) => (
        <div key={retry.sourceId} className="grid justify-items-start gap-2">
          <p className={muted} role="status">
            {retry.error
              ? "Source job status unavailable."
              : retry.settled
                ? "Checking the updated draft…"
                : "Checking the source job before the draft can be approved."}
          </p>
          {retry.error && (
            <Button size="sm" variant="outline" onClick={retry.refresh}>
              Refresh source status
            </Button>
          )}
        </div>
      ))}
      {rows.map(
        ({
          source,
          id,
          retry,
          sourceExcluded,
          failed,
          retryDisabled,
          mayChangeInclusion,
        }) => {
          const updating =
            pendingExclusions !== undefined &&
            pendingExclusions.includes(id) !== sourceExcluded;
          return (
            <div
              className="grid gap-3 rounded-md border border-solid border-border p-4"
              key={id}
              aria-busy={updating}
            >
              <div className="flex flex-wrap items-center justify-between gap-2">
                <SourceName label={sourceName(id, sources, candidate)} />
                <Badge
                  variant={
                    failed && !sourceExcluded ? "destructive" : "secondary"
                  }
                >
                  {sourceExcluded ? "Excluded" : source.status}
                </Badge>
              </div>
              {source.error && (
                <p className={muted}>{analysisIssueText(source.error)}</p>
              )}
              {retry && (
                <p role="status" className={muted}>
                  {retry.error
                    ? "Retry status unavailable"
                    : retry.settled
                      ? "Checking the updated draft…"
                      : (retry.result ?? "Checking retry status…")}
                </p>
              )}
              <div className="flex flex-wrap gap-2">
                {retry?.error && (
                  <Button variant="outline" onClick={retry.refresh}>
                    Refresh source status
                  </Button>
                )}
                {failed && (
                  <Button
                    variant="outline"
                    disabled={retryDisabled}
                    onClick={() => onRetry(id)}
                  >
                    Retry source
                  </Button>
                )}
                {mayChangeInclusion && (
                  <Button
                    variant="outline"
                    disabled={disabled}
                    onClick={() => onSave(toggleExcludedSource(excluded, id))}
                  >
                    {updating
                      ? "Updating…"
                      : sourceExcluded
                        ? "Include source"
                        : "Exclude source"}
                  </Button>
                )}
              </div>
            </div>
          );
        },
      )}
    </section>
  );
}
