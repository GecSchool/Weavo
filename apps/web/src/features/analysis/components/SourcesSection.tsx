import { StatusDot } from "@/shared/components/ui/StatusDot";
import { useDialogSelection } from "@/shared/model/useDialogSelection";
import { AnalysisSourceDetails } from "./AnalysisSourceDetails";
import { PendingSourceRetry } from "./PendingSourceRetry";
import { analysisIssueText } from "../model/analysisFeedback";
import type { ProjectSource } from "@/features/projects/types/projectApi";
import { Button } from "@/shared/components/ui/Button";
import { sourceName, toggleExcludedSource } from "../model/analysisReviewData";
import {
  analysisSourceReview,
  type SourceRetryStatus,
} from "../model/analysisSourceReview";
import type { AnalysisSnapshot, CandidateChanges } from "../types/analysis";
import { heading, muted } from "./reviewStyles";
import { SourceName } from "./SourceName";

const sourceStatus = {
  SUCCEEDED: "Ready",
  FAILED: "Needs review",
  RUNNING: "Analyzing",
  PENDING: "Preparing",
} as Partial<Record<string, string>>;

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
  const details = useDialogSelection<string>();
  const selected = rows.find(({ id }) => id === details.value);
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
        <PendingSourceRetry key={retry.sourceId} retry={retry} />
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
              className="grid gap-2 border-0 border-t border-solid border-border py-4 sm:grid-cols-[minmax(0,1fr)_auto] sm:items-start"
              key={id}
              aria-busy={updating}
            >
              <div className="grid min-w-0 gap-1">
                <SourceName label={sourceName(id, sources, candidate)} />
                <StatusDot
                  className={
                    failed && !sourceExcluded
                      ? "text-destructive"
                      : "text-muted-foreground"
                  }
                >
                  {sourceExcluded
                    ? "Excluded"
                    : (sourceStatus[source.status] ?? "Waiting for analysis")}
                </StatusDot>
              </div>
              {source.error && (
                <p className={`${muted} sm:col-start-1`}>
                  {analysisIssueText(source.error)}
                </p>
              )}
              {retry && (
                <p role="status" className={`${muted} sm:col-start-1`}>
                  {retry.error
                    ? "Retry status unavailable"
                    : retry.settled
                      ? "Checking the updated draft…"
                      : (retry.result ?? "Checking retry status…")}
                </p>
              )}
              <div className="flex flex-wrap items-start gap-2 sm:col-start-2 sm:row-start-1 sm:justify-end">
                {source.status === "SUCCEEDED" && !sourceExcluded && (
                  <Button
                    size="sm"
                    variant="ghost"
                    aria-haspopup="dialog"
                    onClick={() => details.show(id)}
                  >
                    View details
                  </Button>
                )}
                {retry?.error && (
                  <Button variant="outline" onClick={retry.refresh}>
                    Refresh source status
                  </Button>
                )}
                {failed && (
                  <Button
                    variant="ghost"
                    size="sm"
                    disabled={retryDisabled}
                    onClick={() => onRetry(id)}
                  >
                    Retry source
                  </Button>
                )}
                {mayChangeInclusion && (
                  <Button
                    variant="ghost"
                    size="sm"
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
      {selected && (
        <AnalysisSourceDetails
          source={selected.source}
          label={sourceName(selected.id, sources, candidate)}
          status={
            sourceStatus[selected.source.status] ?? "Waiting for analysis"
          }
          open={details.open}
          close={details.close}
          onExitComplete={details.onExitComplete}
        />
      )}
    </section>
  );
}
