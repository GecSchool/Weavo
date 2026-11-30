import { PendingSourceRetry } from "./PendingSourceRetry";
import { Button } from "@/shared/components/ui/Button";
import type { SourceRetryStatus } from "../model/analysisSourceReview";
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
  const included = new Set(
    candidate.source_rules.map((rule) => rule.project_source_id),
  );
  const waiting = addedIds.filter(
    (id) =>
      !included.has(id) && !candidate.excluded_project_source_ids.includes(id),
  );
  const job = retries.find(({ sourceId }) => waiting.includes(sourceId));
  const needsReview = analysisSources.some(
    (source) =>
      waiting.includes(source.project_source_id) &&
      (source.status === "FAILED" || source.error),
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
