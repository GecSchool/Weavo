import { muted, sectionTitle } from "@/shared/components/workspaceStyles";
import type { AppliedChange } from "../types/collection";

import { changeKindLabel, changeStateLabel } from "../model/collectionStatus";

export function ChangeApplicationStatus({ change }: { change: AppliedChange }) {
  const { kind, state, activeSchemaVersion, deletionHeld } = change;
  return (
    <section className="grid gap-3" aria-label="Change application">
      <h2 className={sectionTitle}>{changeKindLabel(kind)}</h2>
      <p role="status">{changeStateLabel(state)}</p>
      <p className={muted}>
        {activeSchemaVersion === null
          ? "No API version is published."
          : `Active API v${activeSchemaVersion}`}
      </p>
      {deletionHeld && (
        <p className={muted}>
          Source removal is on hold. Existing sources stay connected.
        </p>
      )}
    </section>
  );
}
