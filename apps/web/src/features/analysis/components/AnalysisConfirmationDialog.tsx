import { useState } from "react";
import { Checkbox } from "@/shared/components/ui/Checkbox";
import { Button } from "@/shared/components/ui/Button";
import { AlertDialog } from "@/shared/components/ui/Dialog";

import type { useAnalysisReviewFlow } from "../model/useAnalysisReviewFlow";
import type { ReactNode } from "react";

export function AnalysisConfirmationDialog({
  open,
  decision,
  busy,
  revisionChanged,
  blocked,
  onClose,
  onSubmit,
  refreshNotices,
}: ReturnType<typeof useAnalysisReviewFlow>["confirmationDialog"] & {
  refreshNotices: ReactNode;
}) {
  const [acknowledgedDecision, setAcknowledgedDecision] =
    useState<typeof decision>();
  const schemaChange = decision?.schemaChange;
  const acknowledged =
    decision !== undefined && decision === acknowledgedDecision;

  return (
    <AlertDialog
      open={open}
      title={
        decision?.action === "approve"
          ? schemaChange
            ? "Approve schema change?"
            : "Approve this draft?"
          : "Cancel this draft?"
      }
      description={
        decision?.action === "approve"
          ? schemaChange
            ? `API v${decision.activeSchemaVersion} and its data stay active while the replacement is prepared. After a successful switch, the previous API version ends. Older data that was not collected again and existing record IDs may no longer be available.`
            : decision.removalOnly
              ? `Validated revision ${decision.revision} will be submitted to apply the selected source removals.`
              : `Validated revision ${decision.revision} will be submitted for collection and ingestion.`
          : "The draft will be discarded. Active collection settings, if any, remain available."
      }
      onOpenChange={(open) => {
        if (!open && !busy) onClose();
      }}
      actions={
        <>
          <Button variant="outline" onClick={onClose} disabled={!open || busy}>
            Keep reviewing
          </Button>
          <Button
            variant={decision?.action === "cancel" ? "destructive" : "default"}
            disabled={!open || blocked || (schemaChange && !acknowledged)}
            onClick={() => {
              if (open && (!schemaChange || acknowledged)) onSubmit();
            }}
          >
            {decision?.action === "approve" ? "Approve" : "Cancel draft"}
          </Button>
        </>
      }
    >
      {decision && refreshNotices}
      {schemaChange && decision && (
        <label className="mt-4 flex items-start gap-2 text-body-sm">
          <Checkbox
            checked={acknowledged}
            disabled={!open}
            onChange={(event) =>
              setAcknowledgedDecision(
                event.currentTarget.checked ? decision : undefined,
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
