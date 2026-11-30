import { SourceDraftTable } from "./SourceDraftTable";
import { PendingSourceRetry } from "./PendingSourceRetry";
import { useDialogSelection } from "@/shared/model/useDialogSelection";
import type { ProjectSource } from "@/features/projects/types/projectApi";
import { SourceRemovalReview } from "./SourceRemovalReview";
import {
  analysisSourceReview,
  type SourceRetryStatus,
} from "../model/analysisSourceReview";
import { sourceName } from "../model/analysisReviewData";
import type {
  AnalysisSnapshot,
  CandidateChanges,
  SourceChange,
} from "../types/analysis";
import { heading, muted } from "./reviewStyles";
import { DraftSourceAddition } from "./DraftSourceAddition";
import { AnalysisSourceDetails } from "./AnalysisSourceDetails";

type Props = {
  sources: ProjectSource[];
  snapshot: AnalysisSnapshot;
  retries: SourceRetryStatus[];
  addedSourceIds: string[];
  onSave: (change: CandidateChanges) => void;
  retryDisabled: boolean;
  onRetry: (sourceId: string) => void;
  selectedSource?: string;
  input: string;
  setInput: (value: string) => void;
  excluded: string[];
  removed: string[];
  disabled: boolean;
  revision: number;
  requestError?: string;
  requestPending: boolean;
  pendingChange?: SourceChange;
  onChange: (change: SourceChange, afterSave: () => void) => void;
};

export function SourceDraftChanges({
  sources,
  snapshot,
  retries,
  addedSourceIds,
  onSave,
  retryDisabled,
  onRetry,
  selectedSource,
  input,
  setInput,
  excluded,
  removed,
  disabled,
  revision,
  requestError,
  requestPending,
  pendingChange,
  onChange,
}: Props) {
  const details = useDialogSelection<string>();
  const detailId = details.value;
  const removalDialog = useDialogSelection<ProjectSource>();
  const removal = removalDialog.value;
  const review = analysisSourceReview(
    snapshot,
    retries,
    retryDisabled,
    removed,
  );
  const connected = new Map(sources.map((source) => [source.id, source]));
  const urls = new Map(sources.map((source) => [source.id, source.listUrl]));
  for (const rule of snapshot.candidate?.source_rules ?? []) {
    urls.set(rule.project_source_id, rule.navigation.list_url);
  }
  for (const source of snapshot.sources) {
    const id = source.project_source_id;
    if (!urls.has(id))
      urls.set(id, sourceName(id, sources, snapshot.candidate));
  }
  const ordered = [...urls].sort(
    ([left], [right]) =>
      Number(right === selectedSource) - Number(left === selectedSource),
  );
  const detailLabel = detailId && urls.get(detailId);
  const detail = review.rows.find(({ id }) => id === detailId);
  return (
    <section className="grid gap-4" aria-label="Source changes">
      <h2 className={heading}>Source changes</h2>
      <p className={muted}>
        Changes apply after approval. Current sources and published records
        remain available while you review this draft.
      </p>
      {review.pendingRetries.map((retry) => (
        <PendingSourceRetry key={retry.sourceId} retry={retry} compact />
      ))}
      <SourceDraftTable
        ordered={ordered}
        connected={connected}
        review={review}
        removed={removed}
        excluded={excluded}
        addedSourceIds={addedSourceIds}
        pendingChange={pendingChange}
        disabled={disabled}
        retryDisabled={retryDisabled}
        onRetry={onRetry}
        onSave={onSave}
        onDetails={details.show}
        onReviewRemoval={removalDialog.show}
      />
      <DraftSourceAddition
        sources={sources}
        input={input}
        setInput={setInput}
        disabled={disabled}
        pending={pendingChange?.kind === "add"}
        onChange={onChange}
      />
      {detailLabel && (
        <AnalysisSourceDetails
          source={detail?.source}
          label={detailLabel}
          status={
            detail?.failed
              ? "Failed"
              : detail?.source.status === "SUCCEEDED"
                ? "Complete"
                : detail
                  ? "Analysis pending"
                  : "Not analyzed in this draft"
          }
          close={details.close}
          open={details.open}
          onExitComplete={details.onExitComplete}
        />
      )}
      <SourceRemovalReview
        open={removalDialog.open}
        close={removalDialog.close}
        onExitComplete={removalDialog.onExitComplete}
        removal={removal}
        revision={revision}
        requestPending={requestPending}
        requestError={requestError}
        disabled={disabled}
        removing={pendingChange?.kind === "remove"}
        onRemove={() =>
          removal &&
          onChange(
            { kind: "remove", sourceId: removal.id },
            removalDialog.close,
          )
        }
      />
    </section>
  );
}
