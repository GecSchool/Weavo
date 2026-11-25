import Link from "next/link";
import { buttonClasses } from "@/shared/components/ui/Button";
import {
  muted,
  sectionTitle,
  subsectionTitle,
} from "@/shared/components/workspaceStyles";
import type { AppliedChange } from "../types/collection";

import { changeKindLabel, changeStateLabel } from "../model/collectionStatus";

export function ChangeApplicationStatus({
  projectId,
  change,
}: {
  projectId: string;
  change: AppliedChange;
}) {
  const { kind, state, activeSchemaVersion, deletionHeld } = change;
  return (
    <section
      className="grid gap-3 rounded-lg bg-secondary p-4"
      aria-label="Change application"
    >
      <p className="m-0 text-label-sm text-muted-foreground">
        {changeKindLabel(kind)}
      </p>
      <h2 className={sectionTitle}>
        <span role="status">{changeStateLabel(state)}</span>
      </h2>
      <p className={subsectionTitle}>
        {activeSchemaVersion === null
          ? "No API version is published."
          : `Active API v${activeSchemaVersion}`}
      </p>
      {state === "HELD" && (
        <p className={muted}>
          Review the source results for the action needed before switching.
        </p>
      )}
      {state === "COMPLETED" && (
        <div className="flex flex-wrap gap-2">
          <Link
            href={`/projects/${projectId}/collection-settings`}
            className={buttonClasses({
              variant: "outline",
              className: "no-underline",
            })}
          >
            View collection settings
          </Link>
          {activeSchemaVersion !== null && (
            <Link
              href={`/projects/${projectId}/api-access`}
              className={buttonClasses({ className: "no-underline" })}
            >
              View active API
            </Link>
          )}
        </div>
      )}
      {deletionHeld && (
        <p className={muted}>
          Source removal is on hold. Existing sources stay connected.
        </p>
      )}
    </section>
  );
}
