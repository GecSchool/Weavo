"use client";

import { PendingSourceRetry } from "./PendingSourceRetry";
import { useDialogSelection } from "@/shared/model/useDialogSelection";
import type { ProjectSource } from "@/features/projects/types/projectApi";
import { Button } from "@/shared/components/ui/Button";
import { sourceName, toggleExcludedSource } from "../model/analysisReviewData";
import {
  analysisSourceReview,
  type SourceRetryStatus,
} from "../model/analysisSourceReview";
import type { AnalysisSnapshot, CandidateChanges } from "../types/analysis";
import { heading, muted, sourceReviewIntro } from "./reviewStyles";
import { SourceName } from "./SourceName";
import { AnalysisSourceDetails } from "./AnalysisSourceDetails";
import { AnalysisSourceRowLayout } from "./AnalysisSourceRowLayout";
import { AnalysisSourceStatus } from "./AnalysisSourceStatus";

const sourceStatus = {
  SUCCEEDED: "Complete",
  RUNNING: "Analyzing",
  PENDING: "Preparing",
} as Partial<Record<string, string>>;

function sourceStatusLabel(status: string, excluded: boolean, failed: boolean) {
  if (excluded) return "Excluded";
  if (failed) return "Needs review";
  return sourceStatus[status] ?? "Waiting for analysis";
}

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
  const details = useDialogSelection<string>();
  const detailId = details.value;
  const { candidate, excluded, pendingRetries, rows } = analysisSourceReview(
    snapshot,
    retries,
    disabled,
    removalIds,
  );
  const selected = rows.find(({ id }) => id === detailId);
  return (
    <section className="grid gap-6">
      <div className="grid gap-2">
        <h2 className={heading}>Sources</h2>
        <p className={muted}>{sourceReviewIntro}</p>
      </div>
      {snapshot.sources.length === 0 && (
        <p className={muted}>Source results are unavailable.</p>
      )}
      {pendingRetries.map((retry) => (
        <PendingSourceRetry key={retry.sourceId} retry={retry} />
      ))}
      <div>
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
            const label = sourceName(id, sources, candidate);
            const complete = !failed && source.status === "SUCCEEDED";
            const status = sourceStatusLabel(
              source.status,
              sourceExcluded,
              failed,
            );
            const tone = sourceExcluded
              ? "neutral"
              : failed
                ? "issue"
                : complete
                  ? "complete"
                  : "neutral";
            const indicator = (
              <AnalysisSourceStatus label={status} tone={tone} />
            );

            return (
              <AnalysisSourceRowLayout
                key={id}
                busy={updating}
                label={<SourceName label={label} />}
                status={
                  <div className="grid justify-items-start gap-1">
                    {source.error ? (
                      <button
                        type="button"
                        className="cursor-pointer rounded-sm border-0 bg-transparent p-0 font-ui hover:underline focus-visible:outline-2 focus-visible:outline-ring"
                        aria-label={`${status}. View details for ${label}`}
                        aria-haspopup="dialog"
                        onClick={() => details.show(id)}
                      >
                        {indicator}
                      </button>
                    ) : (
                      indicator
                    )}
                    {retry && (
                      <p
                        role="status"
                        className="m-0 text-body-xs text-muted-foreground"
                      >
                        {retry.error
                          ? "Retry status unavailable"
                          : retry.settled
                            ? "Checking the updated draft…"
                            : (retry.result ?? "Checking retry status…")}
                      </p>
                    )}
                  </div>
                }
                actions={
                  <>
                    {complete && !sourceExcluded && (
                      <Button
                        variant="ghost"
                        size="sm"
                        aria-haspopup="dialog"
                        onClick={() => details.show(id)}
                      >
                        View details
                      </Button>
                    )}
                    {retry?.error && (
                      <Button
                        size="sm"
                        variant="outline"
                        onClick={retry.refresh}
                      >
                        Refresh source status
                      </Button>
                    )}
                    {failed && (
                      <Button
                        variant="ghost"
                        size="sm"
                        aria-label="Retry source"
                        disabled={retryDisabled}
                        onClick={() => onRetry(id)}
                      >
                        Retry
                      </Button>
                    )}
                    {mayChangeInclusion && (
                      <Button
                        variant="ghost"
                        size="sm"
                        aria-label={
                          updating
                            ? undefined
                            : sourceExcluded
                              ? "Include source"
                              : "Exclude source"
                        }
                        disabled={disabled}
                        onClick={() =>
                          onSave(toggleExcludedSource(excluded, id))
                        }
                      >
                        {updating
                          ? "Updating…"
                          : sourceExcluded
                            ? "Include"
                            : "Exclude"}
                      </Button>
                    )}
                  </>
                }
              />
            );
          },
        )}
      </div>
      {selected && (
        <AnalysisSourceDetails
          source={selected.source}
          label={sourceName(selected.id, sources, candidate)}
          status={sourceStatusLabel(
            selected.source.status,
            selected.sourceExcluded,
            selected.failed,
          )}
          close={details.close}
          open={details.open}
          onExitComplete={details.onExitComplete}
        />
      )}
    </section>
  );
}
