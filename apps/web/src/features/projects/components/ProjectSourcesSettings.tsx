"use client";

import {
  divider,
  muted,
  sectionTitle,
} from "@/shared/components/workspaceStyles";
import { Button } from "@/shared/components/ui/Button";
import { DraftStartNotice } from "./DraftStartNotice";
import { StatusText } from "./StatusText";
import { useProjectSettingsContext } from "../model/projectSettingsContext";

export function ProjectSourcesSettings() {
  const {
    sources,
    sourceId,
    draftKind,
    draftFailed,
    draftPending,
    draftAction,
    checkingDraft,
    canManageSources,
    openDraft,
  } = useProjectSettingsContext("sources");
  return (
    <section className="grid gap-3" aria-label="Sources">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 className={sectionTitle}>Sources</h2>
        <Button
          variant="outline"
          disabled={!canManageSources}
          onClick={openDraft}
        >
          {checkingDraft
            ? "Checking…"
            : draftPending
              ? "Opening draft…"
              : draftAction === "check"
                ? "Check for draft"
                : "Manage sources"}
        </Button>
      </div>
      <p className="m-0 text-body-xs text-muted-foreground">
        Source additions and removals are reviewed before they are applied.
      </p>
      <DraftStartNotice kind={draftKind} failed={draftFailed} />
      {sources.map((source) => (
        <div
          key={source.id}
          className={`${divider} flex flex-wrap items-center justify-between gap-3 py-3`}
        >
          <p className="m-0 break-all text-body-sm">{source.listUrl}</p>
          {sourceId === source.id && <StatusText status={source.status} />}
        </div>
      ))}
      {!sources.length && (
        <p className={muted}>No sources are connected yet.</p>
      )}
    </section>
  );
}
