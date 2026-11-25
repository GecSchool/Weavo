import type { ActiveSchema } from "@/features/projects/types/activeSchema";
import { LoadingTable } from "@/shared/components/LoadingTable";
import { Button } from "@/shared/components/ui/Button";
import { Table } from "@/shared/components/ui/Table";
import type { ProjectSource } from "@/features/projects/types/projectApi";
import { sampleText } from "../model/analysisReviewData";
import type { useAnalysisApproval } from "../model/useAnalysisApproval";
import type { AnalysisSnapshot, Candidate } from "../types/analysis";
import type { ConnectorSelection } from "../types/analysisEditor";
import { heading, muted, quiet } from "./reviewStyles";
import { SamplesSection } from "./SamplesSection";

export function ResponseComparison({
  active,
  draftVersion,
  published,
  retryPublished,
  snapshot,
  candidate,
  sources,
  onReviewRule,
  ruleEditingDisabled,
  onBack,
}: {
  active: ActiveSchema;
  draftVersion?: number | null;
  published: ReturnType<typeof useAnalysisApproval>["published"];
  retryPublished: () => void;
  snapshot: AnalysisSnapshot;
  candidate: Candidate;
  sources: ProjectSource[];
  onReviewRule: (selection: ConnectorSelection) => void;
  ruleEditingDisabled: boolean;
  onBack: () => void;
}) {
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
            <LoadingTable
              label="Loading published records…"
              columns={Math.max(1, active.fields.length)}
            />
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
              <thead className="text-body-xs">
                <tr>
                  {active.fields.map((field) => (
                    <th
                      scope="col"
                      key={field.field_id}
                      className="font-normal"
                    >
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
      <Button variant="outline" className={quiet} onClick={onBack}>
        Back · Review changes
      </Button>
    </section>
  );
}
