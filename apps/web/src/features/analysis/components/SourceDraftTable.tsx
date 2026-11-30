import type { ProjectSource } from "@/features/projects/types/projectApi";
import { Button } from "@/shared/components/ui/Button";
import { Table } from "@/shared/components/ui/Table";
import { sourceTable } from "@/shared/components/workspaceStyles";
import type { analysisSourceReview } from "../model/analysisSourceReview";
import { toggleExcludedSource } from "../model/analysisReviewData";
import { analysisIssueText } from "../model/analysisFeedback";
import type { CandidateChanges, SourceChange } from "../types/analysis";
import { muted } from "./reviewStyles";

export function SourceDraftTable({
  ordered,
  connected,
  review,
  removed,
  excluded,
  addedSourceIds,
  pendingChange,
  disabled,
  retryDisabled,
  onRetry,
  onSave,
  onDetails,
  onReviewRemoval,
}: {
  ordered: [string, string][];
  connected: ReadonlyMap<string, ProjectSource>;
  review: ReturnType<typeof analysisSourceReview>;
  removed: string[];
  excluded: string[];
  addedSourceIds: string[];
  pendingChange?: SourceChange;
  disabled: boolean;
  retryDisabled: boolean;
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
        {ordered.map(([id, url]) => {
          const source = connected.get(id);
          const row = review.rows.find((item) => item.id === id);
          const queued = removed.includes(id) || excluded.includes(id);
          const addingSource =
            pendingChange?.kind === "add" && pendingChange.url === url;
          const added = addingSource || !source || addedSourceIds.includes(id);
          const removing =
            pendingChange?.kind === "remove" && pendingChange.sourceId === id;
          return (
            <tr
              key={id}
              role="row"
              className={sourceTable.row}
              aria-busy={removing || addingSource}
            >
              <td role="cell" className={sourceTable.source}>
                {url}
              </td>
              <td role="cell" className={sourceTable.cell}>
                <span aria-hidden="true" className={sourceTable.label}>
                  Active
                </span>
                {added ? "—" : "Connected"}
              </td>
              <td role="cell" className={sourceTable.cell}>
                <span aria-hidden="true" className={sourceTable.label}>
                  Draft
                </span>
                {removed.includes(id)
                  ? "Pending removal"
                  : queued
                    ? "Excluded in draft"
                    : added
                      ? "Added in draft"
                      : "Included"}
              </td>
              <td role="cell" className={`col-span-2 ${sourceTable.cell}`}>
                <div className="flex flex-wrap items-start gap-2 lg:grid lg:justify-items-start">
                  {row?.source.error && (
                    <p className={muted}>
                      {analysisIssueText(row.source.error)}
                    </p>
                  )}
                  {addingSource && (
                    <p className={muted} role="status">
                      Analyzing new source…
                    </p>
                  )}
                  {row?.retry && (
                    <p className={muted} role="status">
                      {row.retry.error
                        ? "Retry status unavailable"
                        : (row.retry.result ?? "Checking retry status…")}
                    </p>
                  )}
                  {row?.retry?.error && (
                    <Button
                      size="sm"
                      variant="ghost"
                      onClick={row.retry.refresh}
                    >
                      Refresh source status
                    </Button>
                  )}
                  {row?.failed && !queued && (
                    <Button
                      size="sm"
                      variant="ghost"
                      disabled={row.retryDisabled}
                      onClick={() => onRetry(id)}
                    >
                      Retry source
                    </Button>
                  )}
                  {row?.mayChangeInclusion && !removed.includes(id) && (
                    <Button
                      size="sm"
                      variant="ghost"
                      disabled={retryDisabled}
                      onClick={() => onSave(toggleExcludedSource(excluded, id))}
                    >
                      {row.sourceExcluded ? "Include source" : "Exclude source"}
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
                  {source && !queued && (
                    <Button
                      size="sm"
                      variant="ghost"
                      disabled={disabled}
                      onClick={() => onReviewRemoval(source)}
                    >
                      {removing ? "Removing…" : "Review removal"}
                    </Button>
                  )}
                </div>
              </td>
            </tr>
          );
        })}
      </tbody>
    </Table>
  );
}
