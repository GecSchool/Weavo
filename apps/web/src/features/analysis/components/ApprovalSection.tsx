import type { ActiveSchema } from "@/features/projects/types/activeSchema";
import { previousChangePending } from "../model/analysisFeedback";
import { RuleChangesSection } from "./RuleChangesSection";
import { ResponseComparison } from "./ResponseComparison";
import type { ProjectSource } from "@/features/projects/types/projectApi";
import { RemovalImpactSection } from "./RemovalImpactSection";
import type { sourceRemovalImpact } from "../model/sourceRemovalImpact";
import { Button } from "@/shared/components/ui/Button";
import { Table } from "@/shared/components/ui/Table";
import { useState } from "react";
import { sourceName } from "../model/analysisReviewData";
import { useAnalysisApproval } from "../model/useAnalysisApproval";
import type { AnalysisSnapshot, Candidate } from "../types/analysis";
import type { ConnectorSelection } from "../types/analysisEditor";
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
  removalImpact: ReturnType<typeof sourceRemovalImpact>;
  retryRemovalImpact: () => void;
  onApprove: () => void;
  onViewRules: () => void;
  onReviewRule: (selection: ConnectorSelection) => void;
  ruleEditingDisabled: boolean;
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
  removalImpact,
  retryRemovalImpact,
  onApprove,
  onViewRules,
  onReviewRule,
  ruleEditingDisabled,
}: ApprovalProps) {
  const { sources: removals, removalOnly } = removalImpact;
  const [compare, setCompare] = useState(false);
  const {
    published,
    changes,
    replacesVersion,
    draftVersion,
    excluded,
    included,
    retryPublished,
  } = useAnalysisApproval(projectId, active, candidate, compare);
  if (compare && active) {
    return (
      <ResponseComparison
        active={active}
        draftVersion={draftVersion}
        published={published}
        retryPublished={retryPublished}
        snapshot={snapshot}
        candidate={candidate}
        sources={sources}
        onReviewRule={onReviewRule}
        ruleEditingDisabled={ruleEditingDisabled}
        onBack={() => setCompare(false)}
      />
    );
  }
  return (
    <section className="grid gap-4">
      <h2 className={heading}>
        {active ? "Review changes" : "Review & approve"}
      </h2>
      <p className={muted}>
        Confirm the collection scope and the candidate schema for revision{" "}
        {snapshot.candidate_revision}.
      </p>
      {active && (
        <p className={muted}>
          Active API v{active.schema_version} stays available while changes are
          prepared.
        </p>
      )}
      {active === null && (
        <dl className="m-0 grid text-body-sm">
          {[
            ["Sources included", included.length],
            ["Common fields", candidate.fields.length],
            [
              "Validation",
              snapshot.validation_status === "PASSED"
                ? "Passed"
                : (snapshot.validation_status ?? "Unavailable"),
            ],
            [
              "After approval",
              removalOnly
                ? "Source removal begins"
                : "Initial collection begins",
            ],
          ].map(([label, value]) => (
            <div
              key={label}
              className="flex flex-wrap justify-between gap-2 border-0 border-t border-solid border-border py-4"
            >
              <dt className="text-muted-foreground">{label}</dt>
              <dd className="m-0 font-medium">{value}</dd>
            </div>
          ))}
        </dl>
      )}
      {active && (
        <Table variant="lined">
          <thead className="text-body-xs">
            <tr>
              <th className="font-normal">Change</th>
              <th className="font-normal">Currently active</th>
              <th className="font-normal">Draft</th>
            </tr>
          </thead>
          <tbody>
            <tr>
              <th scope="row" className="text-left font-normal">
                API schema
              </th>
              <td>v{active.schema_version}</td>
              <td>
                {replacesVersion
                  ? `v${draftVersion} after successful switch`
                  : `v${draftVersion} retained`}
              </td>
            </tr>
            {changes.map((change, index) => (
              <tr key={index}>
                <td>{change.label}</td>
                <td>{change.before}</td>
                <td>{change.after}</td>
              </tr>
            ))}
          </tbody>
        </Table>
      )}
      <RuleChangesSection
        snapshot={snapshot}
        candidate={candidate}
        sources={sources}
        onViewRules={onViewRules}
        hasApprovedSettings={!!active}
      />
      {active && replacesVersion && (
        <div className="grid gap-2">
          <h3 className={heading}>Before you approve</h3>
          <p className={muted}>
            Existing data and API v{active.schema_version} stay available while
            all required sources are collected. If a source fails or returns
            zero records, the switch is held.
          </p>
          <p className={muted}>
            After a successful switch, the previous API version ends. Older data
            outside the new collection and existing record IDs may become
            unavailable.
          </p>
        </div>
      )}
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
      {active === null && (
        <div className="grid gap-2">
          <h3 className="m-0 text-title-base">What happens next</h3>
          <p className={muted}>
            {removalOnly
              ? "The selected sources are removed once the change is applied."
              : "Approval starts initial collection. Data and API access become available after collection and processing complete."}
          </p>
        </div>
      )}
      {!!removals.length && (
        <RemovalImpactSection
          impact={removalImpact}
          sourceLabel={(id) => sourceName(id, sources, candidate)}
          retry={retryRemovalImpact}
        />
      )}
      {active && (
        <Button
          variant="outline"
          className={quiet}
          onClick={() => setCompare(true)}
        >
          Compare sample responses
        </Button>
      )}
      {!canApprove && (removalImpact.ready || snapshot.approval_block) && (
        <p role="status" className={muted}>
          {snapshot.approval_block
            ? previousChangePending
            : checkingJobs
              ? "Check the source jobs on the Sources step before approval."
              : "Approval requires successful validation of the current revision for all included sources."}
        </p>
      )}
      <Button
        className="justify-self-end"
        disabled={!canApprove || saving}
        onClick={onApprove}
      >
        {saving
          ? "Submitting…"
          : active === null && !removalOnly
            ? "Approve & start collection"
            : "Approve change"}
      </Button>
    </section>
  );
}
