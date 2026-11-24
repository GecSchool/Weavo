import { LoadingNotice } from "@/shared/components/LoadingNotice";
import { Button } from "@/shared/components/ui/Button";
import type { sourceRemovalImpact } from "../model/sourceRemovalImpact";
import { heading, muted } from "./reviewStyles";

export function RemovalImpactSection({
  impact,
  sourceLabel,
  retry,
}: {
  impact: ReturnType<typeof sourceRemovalImpact>;
  sourceLabel: (sourceId: string) => string;
  retry: () => void;
}) {
  return (
    <section className="grid gap-2" aria-label="Source removal impact">
      <h3 className={heading}>Source removal impact</h3>
      <p className={muted}>
        Review the expected effect before approving this draft.
      </p>
      <dl className="m-0 grid gap-3 text-body-sm">
        {impact.sources.map(({ sourceId, recordCount }) => (
          <div key={sourceId} className="grid gap-1">
            <dt className="break-all">{sourceLabel(sourceId)}</dt>
            <dd className="m-0 font-medium">
              Affected records:{" "}
              {impact.checking ? "checking…" : (recordCount ?? "unavailable")}
            </dd>
          </div>
        ))}
      </dl>
      {impact.checking ? (
        <LoadingNotice>Checking source removal impact…</LoadingNotice>
      ) : !impact.ready ? (
        <div className="grid justify-items-start gap-2">
          <p role="alert" className={muted}>
            Approval is unavailable until the impact can be checked.
          </p>
          <Button variant="outline" onClick={retry}>
            Retry impact check
          </Button>
        </div>
      ) : null}
      <p className={muted}>
        Records are removed only after the change is approved and applied.
      </p>
      {impact.removalOnly && (
        <p className={muted}>
          Source removal does not restart collection for an already published
          configuration.
        </p>
      )}
    </section>
  );
}
