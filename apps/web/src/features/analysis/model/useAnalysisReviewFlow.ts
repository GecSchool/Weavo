import { isTransientReadError } from "@/shared/model/apiFailure";
import { useCurrentAccount } from "@/features/auth/model/useCurrentAccount";
import { dashboardHref } from "@/features/projects/model/projectLinks";
import { useState } from "react";
import { validationMatches } from "../model/analysisRules";
import { useAnalysisReview } from "../model/useAnalysisReview";
import type { AnalysisField, CandidateChanges } from "../types/analysis";
import { type EditorSelection } from "../types/analysisEditor";

export type AnalysisReviewProps = {
  projectId: string;
  analysisId: string;
};

export function useAnalysisReviewFlow({
  projectId,
  analysisId,
}: AnalysisReviewProps) {
  const viewer = useCurrentAccount();
  const review = useAnalysisReview(projectId, analysisId, viewer.data?.userId);
  const [editor, setEditor] = useState<EditorSelection>();
  const [confirmation, setConfirmation] = useState<{
    action: "approve" | "cancel";
    revision: number;
  }>();
  const selectStep = review.setStep;
  const snapshot = review.analysis.data;
  const project = review.project.data;
  const projectUrl = dashboardHref(projectId);
  const name = project?.name ?? "Project";
  const candidate = snapshot?.candidate;
  const refreshError = review.analysis.error;
  const refreshUnavailable =
    review.analysis.isRefetchError && isTransientReadError(refreshError);

  const fields = [...(candidate?.fields ?? [])].sort(
    (left, right) => left.display_order - right.display_order,
  );
  const sources = project?.sources ?? [];
  const active = review.schema.data;
  const sampleCount = snapshot?.recommendation_sample_count;
  const pending =
    snapshot?.validation_status === "PENDING" || !review.draftCurrent;
  const editBlocked =
    review.busy ||
    refreshUnavailable ||
    !review.draftCurrent ||
    !review.receiptReady ||
    !review.project.isSuccess;
  const revisionChanged =
    confirmation !== undefined &&
    confirmation.revision !== snapshot?.candidate_revision;
  const unclassifiedExclusions = active
    ? (candidate?.excluded_project_source_ids ?? []).filter(
        (id) => !review.addedSourceIds.includes(id),
      )
    : [];
  const impactSourceIds = [
    ...new Set([...review.requestedRemovals, ...unclassifiedExclusions]),
  ];
  const canApprove =
    review.receiptReady &&
    review.schema.isSuccess &&
    review.project.isSuccess &&
    !refreshUnavailable &&
    impactSourceIds.length === 0 &&
    !pending &&
    !review.retryRunning &&
    !snapshot?.approval_block &&
    (!snapshot?.rule_changes ||
      snapshot.rule_changes.revision === snapshot.candidate_revision) &&
    !review.busy &&
    !!snapshot &&
    validationMatches(snapshot);

  function save(
    changes: CandidateChanges,
    revision = snapshot?.candidate_revision ?? 0,
  ) {
    if (!editBlocked) {
      review.setNotice("");
      review.save.mutate(
        { revision, changes },
        { onSuccess: () => setEditor(undefined) },
      );
    }
  }

  function selectEditor(selection: EditorSelection) {
    if (editBlocked) return;
    review.save.reset();
    review.setNotice("");
    setEditor(selection);
  }

  function addField() {
    selectEditor({
      type: "field",
      existing: false,
      field: {
        field_id: crypto.randomUUID(),
        api_name: "",
        display_name: "",
        type: "string",
        description: null,
        nullable: true,
        display_order:
          Math.max(-1, ...fields.map(({ display_order }) => display_order)) + 1,
      },
    });
  }

  function editField(field: AnalysisField) {
    selectEditor({ type: "field", existing: true, field });
  }

  const draftClosed = Boolean(
    review.receiptReady &&
    review.project.isSuccess &&
    project &&
    project.currentAnalysisId !== analysisId &&
    (project.currentAnalysisId ||
      project.currentJobId ||
      snapshot?.status === "READY" ||
      snapshot?.status === "FAILED") &&
    snapshot?.status !== "CANCELLED",
  );
  const notReady =
    !snapshot ||
    (review.analysis.isError && !refreshUnavailable) ||
    snapshot.status === "RUNNING" ||
    snapshot.status === "CANCELLED";
  const showStatus =
    !!review.approval || review.canceled || draftClosed || notReady;

  function beginConfirmation(action: "approve" | "cancel") {
    if (snapshot)
      setConfirmation({ action, revision: snapshot.candidate_revision });
  }

  const confirmationBlocked =
    editBlocked ||
    revisionChanged ||
    (confirmation?.action === "approve" && !canApprove);

  function commitConfirmation() {
    if (!confirmation || confirmationBlocked) return;
    if (confirmation.action === "approve")
      review.approve.mutate(confirmation.revision);
    else review.cancel.mutate(confirmation.revision);
    setConfirmation(undefined);
  }

  function retrySource(sourceId: string) {
    if (snapshot)
      review.retry.mutate({ sourceId, revision: snapshot.candidate_revision });
  }

  return {
    projectId,
    viewerName: viewer.data?.name,
    viewerFailed: viewer.isError,
    review: {
      approval: review.approval,
      canceled: review.canceled,
      busy: review.busy,
      reloadAnalysis: review.reloadAnalysis,
      draftFailed: review.analysis.isError,
      draftRefreshing: review.analysis.isFetching,
      projectFailed: review.project.isError,
      projectRefreshing: review.project.isFetching,
      schemaFailed: review.schema.isError,
      notice: review.notice,
      hasError: review.hasError,
      issues: review.issues,
      receiptReady: review.receiptReady,
      step: review.step,
      retries: review.retries,
      pendingExclusions: review.save.isPending
        ? review.save.variables.changes.excluded_project_source_ids
        : undefined,
      saving: review.save.isPending,
      saveError:
        review.save.isError && review.issues.length === 0
          ? review.notice
          : undefined,
      approving: review.approve.isPending,
      retryRunning: review.retryRunning,
    },
    editor,
    closeEditor: () => setEditor(undefined),
    confirmation,
    closeConfirmation: () => setConfirmation(undefined),
    confirmationBlocked,
    commitConfirmation,
    beginConfirmation,
    selectStep,
    snapshot,
    project,
    projectUrl,
    name,
    candidate,
    refreshUnavailable,
    fields,
    sources,
    active,
    sampleCount,
    pending,
    editBlocked,
    revisionChanged,
    impactSourceIds,
    canApprove,
    draftClosed,
    notReady,
    showStatus,
    save,
    selectEditor,
    addField,
    editField,
    retrySource,
    retryAccount: () => void viewer.refetch(),
    retryProject: () => void review.project.refetch(),
    retrySchema: () => void review.schema.refetch(),
  };
}
