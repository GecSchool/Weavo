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
    closeConfirmation,
    review,
    revisionChanged,
    confirmationBlocked,
    removalImpact,
    commitConfirmation,
  } = useAnalysisReviewContext();
  return (
    <AlertDialog
      open={!!confirmation}
      title={
        confirmation?.action === "approve"
          ? "Approve this draft?"
          : "Cancel this draft?"
      }
      description={
        confirmation?.action === "approve"
          ? removalImpact.removalOnly
            ? `Validated revision ${confirmation.revision} will be submitted to apply the selected source removals.`
            : `Validated revision ${confirmation.revision} will be submitted for collection and ingestion.`
          : "The draft will be discarded. Active collection settings, if any, remain available."
      }
      onOpenChange={(open) => {
        if (!open && !review.busy) closeConfirmation();
      }}
      actions={
        <>
          <Button
            variant="outline"
            onClick={closeConfirmation}
            disabled={review.busy}
          >
            Keep reviewing
          </Button>
          <Button
            variant={
              confirmation?.action === "cancel" ? "destructive" : "default"
            }
            disabled={confirmationBlocked}
            onClick={commitConfirmation}
          >
            {confirmation?.action === "approve" ? "Approve" : "Cancel draft"}
          </Button>
        </>
      }
    >
      {confirmation && refreshNotices}
      {revisionChanged && (
        <p className="mt-4 text-body-sm text-destructive" role="alert">
          The draft revision changed. Return to review before confirming.
        </p>
      )}
    </AlertDialog>
  );
}
