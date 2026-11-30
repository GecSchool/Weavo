import { PendingSourceRetry } from "./PendingSourceRetry";
import { Button } from "@/shared/components/ui/Button";
import {
  addedSourceReview,
  type SourceRetryStatus,
} from "../model/analysisSourceReview";
import type { AnalysisSource, Candidate } from "../types/analysis";
import { DraftSourceAddition } from "./DraftSourceAddition";
import type { SourceDraftAddFormProps } from "./SourceDraftAddForm";
import { muted } from "./reviewStyles";

export function CollectionRuleSourceAddition({
  form,
  candidate,
  analysisSources,
  addedIds,
  retries,
  onReviewSources,
}: {
  form: SourceDraftAddFormProps;
  candidate: Candidate;
  analysisSources: AnalysisSource[];
  addedIds: string[];
  retries: SourceRetryStatus[];
  onReviewSources: () => void;
}) {
  const { job, needsReview } = addedSourceReview(
    candidate,
    analysisSources,
    addedIds,
    retries,
  );

  return (
    <div className="grid gap-2">
      <DraftSourceAddition {...form} />
      {needsReview ? (
        <div className="flex flex-wrap items-center gap-2">
          <p className={muted} role="status">
            A new source needs review.
          </p>
          <Button size="sm" variant="link" onClick={onReviewSources}>
            Review sources
          </Button>
        </div>
      ) : (
        job && (
          <PendingSourceRetry
            retry={job}
            runningLabel="Analyzing new source…"
          />
        )
      )}
    </div>
  );
}
