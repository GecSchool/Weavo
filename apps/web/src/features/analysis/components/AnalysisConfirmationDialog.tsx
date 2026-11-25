import { useState } from "react";
import { Checkbox } from "@/shared/components/ui/Checkbox";
import { compareFields } from "../model/schemaChanges";
import { Button } from "@/shared/components/ui/Button";
import { AlertDialog } from "@/shared/components/ui/Dialog";

import { useAnalysisReviewContext } from "../model/analysisReviewContext";
import type { ReactNode } from "react";

export function AnalysisConfirmationDialog({
  refreshNotices,
}: {
  refreshNotices: ReactNode;
}) {
  const {
    confirmation,
    active,
    candidate,
    closeConfirmation,
    review,
    revisionChanged,
    confirmationBlocked,
    removalImpact,
    commitConfirmation,
  } = useAnalysisReviewContext();
  const [acknowledgedRevision, setAcknowledgedRevision] = useState<number>();
  const approving = confirmation?.action === "approve";
  const schemaChange = Boolean(
    approving &&
    active &&
    candidate &&
    compareFields(active, candidate).some(({ structural }) => structural),
  );
  const acknowledged = confirmation?.revision === acknowledgedRevision;
  function close() {
    setAcknowledgedRevision(undefined);
    closeConfirmation();
  }
  return (
    <AlertDialog
      open={!!confirmation}
      title={
        confirmation?.action === "approve"
          ? schemaChange
            ? "Approve schema change?"
            : "Approve this draft?"
          : "Cancel this draft?"
      }
      description={
        confirmation?.action === "approve"
          ? schemaChange
            ? `API v${active?.schema_version} and its data stay active while the replacement is prepared. After a successful switch, the previous API version ends.`
            : removalImpact.removalOnly
              ? `Validated revision ${confirmation.revision} will be submitted to apply the selected source removals.`
              : `Validated revision ${confirmation.revision} will be submitted for collection and ingestion.`
          : "The draft will be discarded. Active collection settings, if any, remain available."
      }
      onOpenChange={(open) => {
        if (!open && !review.busy) close();
      }}
      actions={
        <>
          <Button variant="outline" onClick={close} disabled={review.busy}>
            Keep reviewing
          </Button>
          <Button
            variant={
              confirmation?.action === "cancel" ? "destructive" : "default"
            }
            disabled={confirmationBlocked || (schemaChange && !acknowledged)}
            onClick={() => {
              if (schemaChange && !acknowledged) return;
              setAcknowledgedRevision(undefined);
              commitConfirmation();
            }}
          >
            {confirmation?.action === "approve" ? "Approve" : "Cancel draft"}
          </Button>
        </>
      }
    >
      {confirmation && refreshNotices}
      {schemaChange && confirmation && (
        <label className="mt-4 flex items-start gap-2 text-body-sm">
          <Checkbox
            checked={acknowledged}
            onChange={(event) =>
              setAcknowledgedRevision(
                event.currentTarget.checked ? confirmation.revision : undefined,
              )
            }
          />
          I understand the data and API impact.
        </label>
      )}
      {revisionChanged && (
        <p className="mt-4 text-body-sm text-destructive" role="alert">
          The draft revision changed. Return to review before confirming.
        </p>
      )}
    </AlertDialog>
  );
}
