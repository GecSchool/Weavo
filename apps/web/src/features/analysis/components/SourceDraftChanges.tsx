import { validateSourceUrl } from "../model/sourceDraftChanges";
import { useState } from "react";
import type { ProjectSource } from "@/features/projects/types/projectApi";
import { Button } from "@/shared/components/ui/Button";
import { Dialog } from "@/shared/components/ui/Dialog";
import { FormField } from "@/shared/components/ui/FormField";
import { Input } from "@/shared/components/ui/Input";
import {
  analysisSourceReview,
  type SourceRetryStatus,
} from "../model/analysisSourceReview";
import { sourceName, toggleExcludedSource } from "../model/analysisReviewData";
import { analysisIssueText } from "../model/analysisFeedback";
import { Table } from "@/shared/components/ui/Table";
import type {
  AnalysisSnapshot,
  CandidateChanges,
  SourceChange,
} from "../types/analysis";
import { heading, muted } from "./reviewStyles";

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
  allowSourceChanges: boolean;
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
  allowSourceChanges,
  revision,
  requestError,
  requestPending,
  pendingChange,
  onChange,
}: Props) {
  const [error, setError] = useState("");
  const [adding, setAdding] = useState(false);
  const [removal, setRemoval] = useState<ProjectSource>();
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
  function submitUrl() {
    const result = validateSourceUrl(input, sources);
    if (!result.value) return setError(result.error ?? "");
    onChange({ kind: "add", url: result.value }, () => setInput(""));
  }
  return (
    <section className="grid gap-4" aria-label="Source changes">
      <h2 className={heading}>Source changes</h2>
      <p className={muted}>
        Changes apply after approval. Current sources and published records
        remain available while you review this draft.
      </p>
      {allowSourceChanges && (
        <>
          <Button
            variant="ghost"
            size="sm"
            className="justify-self-start"
            aria-expanded={adding}
            onClick={() => setAdding(!adding)}
          >
            + Add source
          </Button>
          {adding && (
            <form
              className="grid gap-2"
              onSubmit={(event) => {
                event.preventDefault();
                if (!disabled) submitUrl();
              }}
              noValidate
            >
              <FormField
                id="new-source-url"
                label="Public list URL"
                error={error && <span role="alert">{error}</span>}
              >
                {(field) => (
                  <div className="flex flex-wrap gap-2">
                    <Input
                      {...field}
                      type="url"
                      className="min-w-0 flex-1"
                      value={input}
                      onChange={(event) => {
                        setInput(event.target.value);
                        setError("");
                      }}
                      disabled={disabled}
                    />
                    <Button type="submit" disabled={disabled || !input.trim()}>
                      {pendingChange?.kind === "add"
                        ? "Adding…"
                        : "Add source to draft"}
                    </Button>
                  </div>
                )}
              </FormField>
            </form>
          )}
        </>
      )}
      {review.pendingRetries.map((retry) => (
        <p key={retry.sourceId} role="status" className={muted}>
          {retry.error
            ? "Source job status unavailable."
            : "Checking the updated draft…"}
          {retry.error && (
            <Button size="sm" variant="ghost" onClick={retry.refresh}>
              Refresh source status
            </Button>
          )}
        </p>
      ))}
      <Table variant="lined">
        <thead className="text-body-xs text-muted-foreground">
          <tr>
            {["Source", "Active", "Draft", "Review"].map((name) => (
              <th key={name} scope="col" className="text-left font-normal">
                {name}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {ordered.map(([id, url]) => {
            const source = connected.get(id);
            const row = review.rows.find((item) => item.id === id);
            const queued = removed.includes(id) || excluded.includes(id);
            const addingSource =
              pendingChange?.kind === "add" && pendingChange.url === url;
            const added =
              addingSource || !source || addedSourceIds.includes(id);
            const removing =
              pendingChange?.kind === "remove" && pendingChange.sourceId === id;
            return (
              <tr key={id} aria-busy={removing || addingSource}>
                <td className="break-all">{url}</td>
                <td>{added ? "—" : "Connected"}</td>
                <td>
                  {queued
                    ? "Excluded in draft"
                    : added
                      ? "Added in draft"
                      : "Included"}
                </td>
                <td>
                  <div className="grid justify-items-start gap-2">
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
                        {row.retry.result ?? "Checking retry status…"}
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
                        onClick={() =>
                          onSave(toggleExcludedSource(excluded, id))
                        }
                      >
                        {row.sourceExcluded
                          ? "Include source"
                          : "Exclude source"}
                      </Button>
                    )}
                    {allowSourceChanges && source && !queued && (
                      <Button
                        size="sm"
                        variant="ghost"
                        disabled={disabled}
                        onClick={() => setRemoval(source)}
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
      <Dialog
        kind="alertdialog"
        placement="drawer"
        open={!!removal}
        onOpenChange={(open) => {
          if (!open && !requestPending) setRemoval(undefined);
        }}
        title="Add source removal to the draft?"
        description={removal?.listUrl}
        actions={
          <>
            <Button
              variant="outline"
              disabled={requestPending}
              onClick={() => setRemoval(undefined)}
            >
              Cancel
            </Button>
            <Button
              disabled={disabled || !removal}
              onClick={() =>
                removal &&
                onChange({ kind: "remove", sourceId: removal.id }, () =>
                  setRemoval(undefined),
                )
              }
            >
              {pendingChange?.kind === "remove"
                ? "Removing…"
                : "Remove in draft"}
            </Button>
          </>
        }
      >
        {removal && requestError && (
          <p className="m-0 text-body-sm text-destructive" role="alert">
            {requestError}
          </p>
        )}
        <p className={muted}>Draft revision {revision}.</p>
        <p className={muted}>
          Review the impact before final approval. The source stays connected
          until the draft is applied.
        </p>
      </Dialog>
    </section>
  );
}
