import type { ProjectSource } from "@/features/projects/types/projectApi";
import { Button } from "@/shared/components/ui/Button";
import { Table } from "@/shared/components/ui/Table";
import { sourceTable } from "@/shared/components/workspaceStyles";
import type { sourceDraftReview } from "../model/sourceDraftChanges";
import { analysisIssueText } from "../model/analysisFeedback";
import type { CandidateChanges } from "../types/analysis";
import { muted } from "./reviewStyles";

export function SourceDraftTable({
  rows,
  onRetry,
  onSave,
  onDetails,
  onReviewRemoval,
}: {
  rows: ReturnType<typeof sourceDraftReview>["rows"];
  onRetry: (id: string) => void;
  onSave: (change: CandidateChanges) => void;
  onDetails: (id: string) => void;
  onReviewRemoval: (source: ProjectSource) => void;
}) {
  return (
    <Table variant="plain" role="table" className={sourceTable.frame}>
      <thead role="rowgroup" className={sourceTable.head}>
        <tr role="row">
          {["Source", "Active", "Draft", "Review"].map((name, index) => (
            <th
              key={name}
              role="columnheader"
              scope="col"
              className={`p-2 text-left font-normal ${index === 0 ? "lg:w-2/5" : ""}`}
            >
              {name}
            </th>
          ))}
        </tr>
      </thead>
      <tbody role="rowgroup" className={sourceTable.body}>
        {rows.map(
          ({
            id,
            url,
            analysis,
            adding,
            removing,
            connected,
            draftStatus,
            retry,
            retryAction,
            inclusionAction,
            removalAction,
          }) => {
            return (
              <tr
                key={id}
                role="row"
                className={sourceTable.row}
                aria-busy={removing || adding}
              >
                <td role="cell" className={sourceTable.source}>
                  {url}
                </td>
                <td role="cell" className={sourceTable.cell}>
                  <span aria-hidden="true" className={sourceTable.label}>
                    Active
                  </span>
                  {connected ? "Connected" : "—"}
                </td>
                <td role="cell" className={sourceTable.cell}>
                  <span aria-hidden="true" className={sourceTable.label}>
                    Draft
                  </span>
                  {draftStatus}
                </td>
                <td role="cell" className={`col-span-2 ${sourceTable.cell}`}>
                  <div className="flex flex-wrap items-start gap-2 lg:grid lg:justify-items-start">
                    {analysis?.error && (
                      <p className={muted}>
                        {analysisIssueText(analysis.error)}
                      </p>
                    )}
                    {adding && (
                      <p className={muted} role="status">
                        Analyzing new source…
                      </p>
                    )}
                    {retry && (
                      <p className={muted} role="status">
                        {retry.error
                          ? "Retry status unavailable"
                          : (retry.result ?? "Checking retry status…")}
                      </p>
                    )}
                    {retry?.error && (
                      <Button size="sm" variant="ghost" onClick={retry.refresh}>
                        Refresh source status
                      </Button>
                    )}
                    {retryAction && (
                      <Button
                        size="sm"
                        variant="ghost"
                        disabled={retryAction.disabled}
                        onClick={() => onRetry(id)}
                      >
                        Retry source
                      </Button>
                    )}
                    {inclusionAction && (
                      <Button
                        size="sm"
                        variant="ghost"
                        disabled={inclusionAction.disabled}
                        onClick={() => onSave(inclusionAction.change)}
                      >
                        {inclusionAction.include
                          ? "Include source"
                          : "Exclude source"}
                      </Button>
                    )}
                    <Button
                      size="sm"
                      variant="ghost"
                      aria-label={`View details for ${url}`}
                      aria-haspopup="dialog"
                      onClick={() => onDetails(id)}
                    >
                      View details
                    </Button>
                    {removalAction && (
                      <Button
                        size="sm"
                        variant="ghost"
                        disabled={removalAction.disabled}
                        onClick={() => onReviewRemoval(removalAction.source)}
                      >
                        {removing ? "Removing…" : "Review removal"}
                      </Button>
                    )}
                  </div>
                </td>
              </tr>
            );
          },
        )}
      </tbody>
    </Table>
  );
}
