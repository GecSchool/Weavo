import type { Ref } from "react";
import type { ActiveSchema } from "@/features/projects/types/activeSchema";
import { Button } from "@/shared/components/ui/Button";
import { subsectionTitle } from "@/shared/components/workspaceStyles";
import type { useAnalysisApproval } from "../model/useAnalysisApproval";
import type { Candidate } from "../types/analysis";
import { ResponseSamples } from "./ResponseSamples";
import { heading, muted } from "./reviewStyles";

const column = "grid min-w-0 content-start gap-4";
const version = "m-0 text-body-xs text-muted-foreground";

export function ResponseComparison({
  active,
  draftVersion,
  published,
  retryPublished,
  draftRecords,
  candidate,
  draftSamplesState,
  titleRef,
}: {
  active: ActiveSchema;
  draftVersion: number;
  published: ReturnType<typeof useAnalysisApproval>["published"];
  retryPublished: () => void;
  draftRecords: ReturnType<typeof useAnalysisApproval>["draftRecords"];
  candidate: Candidate;
  draftSamplesState: "loading" | "unavailable" | "ready";
  titleRef: Ref<HTMLHeadingElement>;
}) {
  const draftFields = [...candidate.fields].sort(
    (left, right) => left.display_order - right.display_order,
  );
  return (
    <section className="grid min-w-0 content-start gap-6 motion-safe:animate-fade-in lg:min-h-analysis-response-comparison">
      <header className="grid gap-2">
        <h2 ref={titleRef} tabIndex={-1} className={heading}>
          Compare sample responses
        </h2>
        <p className={muted}>
          Previous and draft samples are shown independently.
        </p>
      </header>
      <div className="grid gap-2">
        <h3 className={subsectionTitle}>Automatic matching unavailable</h3>
        <p className={muted}>
          These examples are not confirmed to represent the same source record.
        </p>
      </div>
      <div className="grid min-w-0 gap-6 md:grid-cols-2 md:gap-10">
        <section className={column} aria-label="Current response">
          <header className="grid gap-2">
            <h3 className={subsectionTitle}>Current response</h3>
            <p className={version}>API v{active.schemaVersion}</p>
          </header>
          {published.isError ? (
            <div>
              <p role="alert" className={muted}>
                Published records are unavailable.
              </p>
              <Button variant="link" onClick={retryPublished}>
                Try again
              </Button>
            </div>
          ) : (
            <ResponseSamples
              label="Current response"
              fields={active.fields}
              records={published.data}
              loadingLabel="Loading published records…"
            />
          )}
        </section>
        <section className={column} aria-label="Draft response">
          <header className="grid gap-2">
            <h3 className={subsectionTitle}>Draft response</h3>
            <p className={version}>Candidate v{draftVersion}</p>
          </header>
          {draftSamplesState === "unavailable" ? (
            <p role="status" className={muted}>
              Draft samples are unavailable for this revision.
            </p>
          ) : (
            <ResponseSamples
              label="Draft response"
              fields={draftFields.map(({ field_id, api_name }) => ({
                fieldId: field_id,
                apiName: api_name,
              }))}
              records={draftRecords}
              loadingLabel="Checking draft samples…"
            />
          )}
        </section>
      </div>
    </section>
  );
}
