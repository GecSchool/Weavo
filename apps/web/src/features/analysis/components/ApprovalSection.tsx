import { InitialApprovalSummary } from "./InitialApprovalSummary";
import { ApprovalChangeSummary } from "./ApprovalChangeSummary";
import type { ActiveSchema } from "@/features/projects/types/activeSchema";
import { previousChangePending } from "../model/analysisFeedback";
import { RuleChangesSection } from "./RuleChangesSection";
import { ResponseComparison } from "./ResponseComparison";
import type { ProjectSource } from "@/features/projects/types/projectApi";
import { Button } from "@/shared/components/ui/Button";
import { classes } from "@/shared/components/ui/classNames";
import { useEffect, useRef, useState } from "react";
import { sourceName } from "../model/analysisReviewData";
import { useAnalysisApproval } from "../model/useAnalysisApproval";
import type { AnalysisSnapshot, Candidate } from "../types/analysis";
import { ApprovalActions } from "./ApprovalActions";
import { heading, muted, quiet } from "./reviewStyles";

type ApprovalProps = {
  projectId: string;
  active: ActiveSchema | null | undefined;
  canApprove: boolean;
  saving: boolean;
  checkingJobs: boolean;
  snapshot: AnalysisSnapshot;
  candidate: Candidate;
  sources: ProjectSource[];
  addedSourceIds: string[];
  initialApproval: boolean;
  draftSamplesState: "loading" | "unavailable" | "ready";
  impactSourceIds: string[];
  onApprove: () => void;
  onViewRules: () => void;
  onBack: () => void;
  onCancel: () => void;
  cancelDisabled: boolean;
};

export function ApprovalSection({
  projectId,
  active,
  canApprove,
  saving,
  checkingJobs,
  snapshot,
  candidate,
  sources,
  addedSourceIds,
  initialApproval,
  draftSamplesState,
  impactSourceIds,
  onApprove,
  onViewRules,
  onBack,
  onCancel,
  cancelDisabled,
}: ApprovalProps) {
  const [view, setView] = useState<"review" | "comparison" | "returned">(
    "review",
  );
  const compare = view === "comparison";
  const compareButton = useRef<HTMLButtonElement>(null);
  const compareTitle = useRef<HTMLHeadingElement>(null);
  const moveFocus = useRef(false);
  useEffect(() => {
    if (!moveFocus.current) return;
    (compare ? compareTitle.current : compareButton.current)?.focus();
    moveFocus.current = false;
  }, [compare]);

  function showComparison(visible: boolean) {
    moveFocus.current = true;
    setView(visible ? "comparison" : "returned");
  }

  const {
    published,
    changes,
    replacesVersion,
    draftVersion,
    excluded,
    included,
    retryPublished,
    sourceComparison,
    draftRecords,
  } = useAnalysisApproval(projectId, active, candidate, compare, {
    snapshot,
    sources,
    addedSourceIds,
    removedSourceIds: [],
    draftSamplesReady: draftSamplesState === "ready",
  });
  if (compare && active) {
    return (
      <div className="grid min-w-0 gap-6">
        <ResponseComparison
          active={active}
          draftVersion={draftVersion ?? active.schemaVersion}
          published={published}
          retryPublished={retryPublished}
          candidate={candidate}
          draftRecords={draftRecords}
          draftSamplesState={draftSamplesState}
          titleRef={compareTitle}
        />
        <ApprovalActions
          backLabel="Back · Review changes"
          onBack={() => showComparison(false)}
          onCancel={onCancel}
          cancelDisabled={cancelDisabled}
          action={{
            label: "Review changes",
            onClick: () => showComparison(false),
          }}
          className="min-h-12"
        />
      </div>
    );
  }
  return (
    <section
      className={classes(
        "grid min-w-0",
        active ? "gap-6" : "gap-4",
        view === "returned" && "motion-safe:animate-fade-in",
      )}
    >
      <div
        className={`grid min-w-0 content-start gap-4 ${active ? "lg:min-h-analysis-change-review" : ""}`}
      >
        <h2 className={heading}>
          {active ? "Review changes" : "Review & approve"}
        </h2>
        <p className={muted}>
          {initialApproval
            ? "Initial setup · No existing API version"
            : active
              ? "Compare the active configuration with the validated draft."
              : `Confirm the collection scope for revision ${snapshot.candidate_revision}.`}
        </p>
        {active === null && (
          <InitialApprovalSummary
            includedCount={included.length}
            fieldCount={candidate.fields.length}
            validationStatus={snapshot.validation_status}
          />
        )}
        {active && (
          <ApprovalChangeSummary
            activeVersion={active.schemaVersion}
            draftVersion={draftVersion}
            replacesVersion={replacesVersion}
            changes={changes}
            sourceComparison={sourceComparison}
          />
        )}
        <RuleChangesSection
          snapshot={snapshot}
          candidate={candidate}
          sources={sources}
          onViewRules={onViewRules}
          hasApprovedSettings={!!active}
        />
        {active && (
          <div className="grid gap-2">
            <h3 className={heading}>Before you approve</h3>
            {replacesVersion ? (
              <>
                <p className={muted}>
                  Existing data and API v{active.schemaVersion} stay available
                  while the new data is prepared.
                </p>
                <p className={muted}>
                  If a required source fails or returns zero records, the switch
                  is held and API v{active.schemaVersion} stays active.
                </p>
                <p className={muted}>
                  After a successful switch, the previous API version ends.
                  Older data outside the new collection and existing record IDs
                  may become unavailable.
                </p>
              </>
            ) : (
              <p className={muted}>
                Active API v{active.schemaVersion} stays available while changes
                are prepared.
              </p>
            )}
          </div>
        )}
        {active === null && (
          <div className="grid gap-2">
            <h3 className="m-0 text-body-sm font-semibold">
              Included sources ({included.length})
            </h3>
            <ul className="m-0 grid gap-1 text-body-sm">
              {included.map((rule) => (
                <li className="break-all" key={rule.project_source_id}>
                  {sourceName(rule.project_source_id, sources, candidate)}
                </li>
              ))}
            </ul>
            {!!excluded.length && (
              <>
                <h3 className="m-0 text-body-sm font-semibold">
                  Excluded sources ({excluded.length})
                </h3>
                <ul className="m-0 grid gap-1 text-body-sm">
                  {excluded.map((id) => (
                    <li className="break-all" key={id}>
                      {sourceName(id, sources, candidate)}
                    </li>
                  ))}
                </ul>
              </>
            )}
          </div>
        )}
        {active === null && (
          <div className="grid gap-2">
            <h3 className="m-0 text-title-base">What happens next</h3>
            <p className={muted}>
              Approval starts initial collection. Data and API access become
              available after collection and processing complete.
            </p>
          </div>
        )}
        {impactSourceIds.length > 0 && (
          <section className="grid gap-2" aria-label="Source removal impact">
            <h3 className={heading}>Source removal impact</h3>
            {impactSourceIds.map((id) => (
              <p key={id} className="m-0 break-all text-body-sm">
                {sourceName(id, sources, candidate)}
              </p>
            ))}
            <p role="alert" className={muted}>
              Affected records: unavailable. Approval is unavailable until the
              impact can be checked.
            </p>
            <p className={muted}>
              Records are removed only after the change is approved and applied.
            </p>
          </section>
        )}
        {active && (
          <Button
            variant="outline"
            className={quiet}
            ref={compareButton}
            onClick={() => showComparison(true)}
          >
            Compare sample responses
          </Button>
        )}
        {!canApprove && impactSourceIds.length === 0 && (
          <p role="status" className={muted}>
            {snapshot.approval_block
              ? previousChangePending
              : checkingJobs
                ? "Check the source jobs on the Sources step before approval."
                : "Approval requires successful validation of the current revision for all included sources."}
          </p>
        )}
      </div>
      <ApprovalActions
        backLabel="Back · Samples"
        onBack={onBack}
        onCancel={onCancel}
        cancelDisabled={cancelDisabled}
        className={active ? "min-h-12" : undefined}
        action={{
          label: saving
            ? "Submitting…"
            : initialApproval
              ? "Approve & start collection"
              : "Approve change",
          disabled: !canApprove || saving,
          onClick: onApprove,
        }}
      />
    </section>
  );
}
