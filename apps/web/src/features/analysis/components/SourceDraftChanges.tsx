import { SourceDraftTable } from "./SourceDraftTable";
import { PendingSourceRetry } from "./PendingSourceRetry";
import { useDialogSelection } from "@/shared/model/useDialogSelection";
import type { ProjectSource } from "@/features/projects/types/projectApi";
import { SourceRemovalReview } from "./SourceRemovalReview";
import type { SourceRetryStatus } from "../model/analysisSourceReview";
import { sourceDraftReview } from "../model/sourceDraftChanges";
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
  const { rows, pendingRetries } = sourceDraftReview({
    snapshot,
    sources,
    retries,
    addedSourceIds,
    removed,
    excluded,
    selectedSource,
    pendingChange,
    retryDisabled,
    disabled,
  });
  const detail = rows.find(({ id }) => id === detailId);
  return (
    <section className="grid gap-4" aria-label="Source changes">
      <h2 className={heading}>Source changes</h2>
      <p className={muted}>
        Changes apply after approval. Current sources and published records
        remain available while you review this draft.
      </p>
      {pendingRetries.map((retry) => (
        <PendingSourceRetry key={retry.sourceId} retry={retry} compact />
      ))}
      <SourceDraftTable
        rows={rows}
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
      {detail && (
        <AnalysisSourceDetails
          source={detail.analysis}
          label={detail.url}
          status={detail.detailStatus}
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
