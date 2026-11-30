import { useRef, useState } from "react";
import type { ActiveSchema } from "@/features/projects/types/activeSchema";
import type { AnalysisSnapshot } from "../types/analysis";
import { describeSchemaChange } from "./schemaChanges";
import type { useAnalysisReview } from "./useAnalysisReview";

export function useReviewConfirmation(
  review: Pick<
    ReturnType<typeof useAnalysisReview>,
    "approval" | "approve" | "cancel"
  >,
  snapshot: AnalysisSnapshot | undefined,
  canApprove: boolean,
  editBlocked: boolean,
  initialApproval: boolean,
  {
    active,
    removalOnly = false,
  }: { active?: ActiveSchema | null; removalOnly?: boolean },
) {
  const submittingApproval = useRef(false);
  const [dialog, setDialog] = useState<{
    open: boolean;
    decision: {
      action: "approve" | "cancel";
      revision: number;
      activeSchemaVersion?: number;
      schemaChange: boolean;
      removalOnly: boolean;
    };
  }>();
  const confirmation = dialog?.decision;
  const confirmationOpen = dialog?.open ?? false;

  function closeConfirmation() {
    // Keep the decision mounted while the dialog fades out.
    setDialog((current) => current && { ...current, open: false });
  }
  const revisionChanged =
    confirmation !== undefined &&
    confirmation.revision !== snapshot?.candidate_revision;
  function submitApproval(revision: number) {
    if (!canApprove || review.approval || submittingApproval.current) return;
    submittingApproval.current = true;
    review.approve.mutate(revision, {
      onSettled: () => {
        submittingApproval.current = false;
      },
    });
  }

  function requestApproval() {
    if (!canApprove || !snapshot) return;
    if (initialApproval) submitApproval(snapshot.candidate_revision);
    else beginConfirmation("approve");
  }

  function beginConfirmation(action: "approve" | "cancel") {
    if (!snapshot) return;
    const candidate = snapshot.candidate;
    const schemaChange = Boolean(
      action === "approve" &&
      active &&
      candidate &&
      describeSchemaChange(active, candidate).replacesVersion,
    );
    setDialog({
      open: true,
      decision: {
        action,
        revision: snapshot.candidate_revision,
        activeSchemaVersion: active?.schemaVersion,
        schemaChange,
        removalOnly,
      },
    });
  }

  const confirmationBlocked =
    editBlocked ||
    revisionChanged ||
    (confirmation?.action === "approve" && !canApprove);

  function commitConfirmation() {
    if (!confirmationOpen || !confirmation || confirmationBlocked) return;
    if (confirmation.action === "approve")
      submitApproval(confirmation.revision);
    else review.cancel.mutate(confirmation.revision);
    closeConfirmation();
  }

  return {
    confirmation,
    confirmationOpen,
    closeConfirmation,
    confirmationBlocked,
    commitConfirmation,
    beginConfirmation,
    revisionChanged,
    requestApproval,
  };
}
