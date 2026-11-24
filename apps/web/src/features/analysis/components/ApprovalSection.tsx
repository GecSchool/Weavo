import type { ProjectSource } from "@/features/projects/types/projectApi";
import { Button } from "@/shared/components/ui/Button";
import { Table } from "@/shared/components/ui/Table";
import { useState } from "react";
import { sampleText, sourceName } from "../model/analysisReviewData";
import { useAnalysisApproval } from "../model/useAnalysisApproval";
import type {
  ActiveSchema,
  AnalysisSnapshot,
  Candidate,
} from "../types/analysis";
import type { ConnectorSelection } from "../types/analysisEditor";
import { heading, muted, quiet } from "./reviewStyles";
import { SamplesSection } from "./SamplesSection";

type ApprovalProps = {
  projectId: string;
  active: ActiveSchema | null | undefined;
  canApprove: boolean;
  saving: boolean;
  checkingJobs: boolean;
  snapshot: AnalysisSnapshot;
  candidate: Candidate;
  sources: ProjectSource[];
  impactSourceIds: string[];
  onApprove: () => void;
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
  impactSourceIds,
  onApprove,
  onReviewRule,
  ruleEditingDisabled,
}: ApprovalProps) {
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
      <section className="grid gap-4">
        <h2 className={heading}>Compare sample responses</h2>
        <div className="grid gap-1">
          <h3 className="m-0 text-body-sm font-semibold">
            Automatic matching unavailable
          </h3>
          <p className={muted}>
            These examples are shown independently. They may represent different
            source records.
          </p>
        </div>
        <div className="grid min-w-0 gap-6 md:grid-cols-2">
          <section className="grid min-w-0 content-start gap-3">
            <h3 className={heading}>Current response</h3>
            <p className={muted}>Active API v{active.schema_version}</p>
            {published.isPending && (
              <p role="status" className={muted}>
                Loading published records…
              </p>
            )}
            {published.isError && (
              <div>
                <p role="alert" className={muted}>
                  Published records are unavailable.
                </p>
                <Button variant="link" onClick={retryPublished}>
                  Try again
                </Button>
              </div>
            )}
            {published.data?.length === 0 && (
              <p className={muted}>No published records are available.</p>
            )}
            {!!published.data?.length && (
              <Table variant="lined">
                <thead>
                  <tr>
                    {active.fields.map((field) => (
                      <th scope="col" key={field.field_id}>
                        {field.api_name}
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {published.data.map((row, index) => (
                    <tr key={index}>
                      {active.fields.map((field) => {
                        const value = row[field.api_name];
                        const display =
                          typeof value === "string" ||
                          typeof value === "number" ||
                          typeof value === "boolean" ||
                          value === null
                            ? sampleText(value)
                            : "—";
                        return (
                          <td className="break-words" key={field.field_id}>
                            {display}
                          </td>
                        );
                      })}
                    </tr>
                  ))}
                </tbody>
              </Table>
            )}
          </section>
          <section className="grid min-w-0 content-start gap-3">
            <h3 className={heading}>Draft response</h3>
            <p className={muted}>Candidate API v{draftVersion}</p>
            <SamplesSection
              snapshot={snapshot}
              fields={candidate.fields}
              sources={sources}
              onReviewRule={onReviewRule}
              ruleEditingDisabled={ruleEditingDisabled}
            />
          </section>
        </div>
        <Button
          variant="outline"
          className={quiet}
          onClick={() => setCompare(false)}
        >
          Back · Review changes
        </Button>
      </section>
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
            ["After approval", "Initial collection begins"],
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
          <thead>
            <tr>
              <th>Change</th>
              <th>Currently active</th>
              <th>Draft</th>
            </tr>
          </thead>
          <tbody>
            <tr>
              <th scope="row" className="text-left font-medium">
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
      {active && replacesVersion && (
        <div className="grid gap-2">
          <h3 className="m-0 text-body-sm font-semibold">Before you approve</h3>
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
          <h3 className="m-0 text-body-sm font-semibold">What happens next</h3>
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
          onClick={() => setCompare(true)}
        >
          Compare sample responses
        </Button>
      )}
      {!canApprove && impactSourceIds.length === 0 && (
        <p role="status" className={muted}>
          {checkingJobs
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
          : active === null
            ? "Approve & start collection"
            : "Approve change"}
      </Button>
    </section>
  );
}
