import { validateSourceUrl } from "../model/sourceDraftChanges";
import { useState } from "react";
import type { ProjectSource } from "@/features/projects/types/projectApi";
import { Button } from "@/shared/components/ui/Button";
import { AlertDialog } from "@/shared/components/ui/Dialog";
import { FormField } from "@/shared/components/ui/FormField";
import { Input } from "@/shared/components/ui/Input";
import type { SourceChange } from "../types/analysis";
import { heading, muted } from "./reviewStyles";

type Props = {
  sources: ProjectSource[];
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
  const [error, setError] = useState("");
  const [removal, setRemoval] = useState<ProjectSource>();
  const ordered = [...sources].sort(
    (left, right) =>
      Number(right.id === selectedSource) - Number(left.id === selectedSource),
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
      {ordered.map((source) => {
        const queued =
          removed.includes(source.id) || excluded.includes(source.id);
        const removing =
          pendingChange?.kind === "remove" &&
          pendingChange.sourceId === source.id;
        return (
          <div
            key={source.id}
            aria-busy={removing}
            className="flex flex-wrap items-center justify-between gap-2 border-0 border-t border-solid border-border py-3"
          >
            <span className="break-all text-body-sm">{source.listUrl}</span>
            {queued ? (
              <span className={muted}>Excluded in draft</span>
            ) : (
              <Button
                size="sm"
                variant="outline"
                disabled={disabled}
                onClick={() => setRemoval(source)}
              >
                {removing ? "Removing…" : "Review removal"}
              </Button>
            )}
          </div>
        );
      })}
      <AlertDialog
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
      </AlertDialog>
    </section>
  );
}
