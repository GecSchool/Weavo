import Link from "next/link";
import { buttonClasses } from "@/shared/components/ui/Button";
import { OperationProgressBar } from "@/shared/components/ui/OperationProgressBar";
import {
  muted,
  sectionTitle,
  subsectionTitle,
} from "@/shared/components/workspaceStyles";
import type { AppliedChange } from "../types/collection";
import { changeKindLabel, changeStateLabel } from "../model/collectionStatus";

const descriptions = {
  APPLYING: "The approved configuration is being applied.",
  HELD: "Review the affected sources before continuing with this change.",
  COMPLETED: "The new configuration is now active.",
  FAILED:
    "This change could not be applied. Review the source results for details.",
};

export function ChangeApplicationStatus({
  projectId,
  change,
  hasSourceResults,
}: {
  projectId: string;
  change: AppliedChange;
  hasSourceResults: boolean;
}) {
  const { kind, state, activeSchemaVersion, deletionHeld } = change;
  const reviewing = state === "HELD" || state === "FAILED";
  return (
    <section className="grid gap-4" aria-label="Change application">
      <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg bg-secondary p-4">
        <p className="m-0 text-label-sm">{changeKindLabel(kind)}</p>
        <p className="m-0 text-body-xs text-muted-foreground">
          {activeSchemaVersion === null
            ? "No API version is published."
            : `Active API v${activeSchemaVersion}`}
        </p>
      </div>
      <div className="grid gap-3">
        <h2 className={sectionTitle}>
          <span role="status">{changeStateLabel(state)}</span>
        </h2>
        <p className={muted}>{descriptions[state]}</p>
        {state === "APPLYING" && <OperationProgressBar />}
        {deletionHeld && (
          <p className={subsectionTitle}>
            Source removal is on hold. Existing sources stay connected.
          </p>
        )}
      </div>
      <div className="flex flex-wrap gap-2">
        <Link
          href={`/projects/${encodeURIComponent(projectId)}/collection-settings`}
          className={buttonClasses({
            variant: "outline",
            className: "no-underline",
          })}
        >
          View collection settings
        </Link>
        {reviewing && hasSourceResults && (
          <a
            href="#source-results"
            className={buttonClasses({ className: "no-underline" })}
          >
            Review affected sources
          </a>
        )}
        {state === "COMPLETED" && activeSchemaVersion !== null && (
          <Link
            href={`/projects/${encodeURIComponent(projectId)}/api-access`}
            className={buttonClasses({ className: "no-underline" })}
          >
            View active API
          </Link>
        )}
      </div>
    </section>
  );
}
