import { isTransientReadError } from "@/shared/model/apiFailure";
import { useCurrentAccount } from "@/features/auth/model/useCurrentAccount";
import { dashboardHref } from "@/features/projects/model/projectLinks";
import { useRememberLastProject } from "@/features/projects/model/lastProject";
import { useReviewNavigation } from "./useReviewNavigation";
import type { SourceChange } from "../types/analysis";
import { analysisCanApprove } from "./analysisCanApprove";
import { useReviewConfirmation } from "./useReviewConfirmation";
import { useReviewEditor } from "./useReviewEditor";
import { useAnalysisReview } from "../model/useAnalysisReview";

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
  useRememberLastProject(
    viewer.data?.userId,
    review.project.isSuccess ? review.project.data.id : undefined,
  );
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
  const settingsDraft = snapshot?.mode
    ? snapshot.mode !== "initial"
    : Boolean(active);

  const navigation = useReviewNavigation(review, settingsDraft);
  const readyCandidate = snapshot?.status === "READY" && !!candidate;
  const awaitingDraftKind =
    readyCandidate &&
    (review.project.isPending ||
      (review.project.isSuccess && review.schema.isPending));
  const sampleCount = snapshot?.recommendation_sample_count;
  const smallSampleCount =
    sampleCount != null && sampleCount < 10 ? sampleCount : undefined;
  const pending =
    snapshot?.validation_status === "PENDING" || !review.draftCurrent;
  const editBlocked =
    awaitingDraftKind ||
    review.busy ||
    refreshUnavailable ||
    !review.draftCurrent ||
    !review.receiptReady ||
    !review.project.isSuccess;
  const unclassifiedExclusions = settingsDraft
    ? (candidate?.excluded_project_source_ids ?? []).filter(
        (id) => !review.addedSourceIds.includes(id),
      )
    : [];
  const impactSourceIds = [
    ...new Set([...review.requestedRemovals, ...unclassifiedExclusions]),
  ];
  const canApprove = analysisCanApprove({
    snapshot,
    receiptReady: review.receiptReady,
    currentMetadata: review.schema.isSuccess && review.project.isSuccess,
    refreshUnavailable,
    removalReady: impactSourceIds.length === 0,
    pending,
    retryRunning: review.retryRunning,
    busy: review.busy,
  });

  const editor = useReviewEditor(review, snapshot, fields, editBlocked);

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

  const initialApproval =
    !settingsDraft && active === null && impactSourceIds.length === 0;

  const confirmation = useReviewConfirmation(
    review,
    snapshot,
    canApprove,
    editBlocked,
    initialApproval,
    { active },
  );

  function retrySource(sourceId: string) {
    if (snapshot)
      review.retry.mutate({ sourceId, revision: snapshot.candidate_revision });
  }

  const step = awaitingDraftKind ? 0 : review.step;
  const initialSources = !settingsDraft && step === 0;
  const needsSourceReview =
    initialSources &&
    snapshot?.sources.some(
      (source) =>
        (source.status === "FAILED" || source.error !== null) &&
        !candidate?.excluded_project_source_ids.includes(
          source.project_source_id,
        ),
    ) === true;
  const cancelDisabled = editBlocked || (snapshot?.candidate_revision ?? 0) < 1;
  const draftSamplesState: "unavailable" | "loading" | "ready" =
    refreshUnavailable ? "unavailable" : pending ? "loading" : "ready";
  const showSources = !candidate || step === 0;
  function changeSource(change: SourceChange, afterSave: () => void) {
    if (!snapshot) return;
    review.changeSource.mutate(
      { change, revision: snapshot.candidate_revision },
      { onSuccess: afterSave },
    );
  }
  const initialSourceAddition =
    !settingsDraft &&
    active === null &&
    candidate &&
    project &&
    !awaitingDraftKind
      ? {
          sources,
          input: navigation.sourceUrl,
          setInput: navigation.setSourceUrl,
          disabled:
            editBlocked ||
            review.retryRunning ||
            pending ||
            snapshot.status !== "READY",
          pending: review.changeSource.isPending,
          onChange: changeSource,
        }
      : undefined;

  return {
    navigation: {
      ...navigation,
      step,
      awaitingDraftKind,
    },
    sourceReview: {
      initialSources,
      needsSourceReview,
      showSources,
      sources,
      impactSourceIds,
      retrySource,
      initialSourceAddition,
      retries: review.retries,
      pendingExclusions: review.save.isPending
        ? review.save.variables.changes.excluded_project_source_ids
        : undefined,
      addedSourceIds: review.addedSourceIds,
    },
    approval: {
      cancelDisabled,
      draftSamplesState,
      initialApproval,
      canApprove,
      confirmationOpen: confirmation.confirmationOpen,
      beginConfirmation: confirmation.beginConfirmation,
      requestApproval: confirmation.requestApproval,
      approving: review.approve.isPending,
      retryRunning: review.retryRunning,
    },
    document: {
      projectId,
      settingsDraft,
      snapshot,
      name,
      candidate,
      fields,
      active,
      smallSampleCount,
      pending,
    },
    viewerName: viewer.data?.name,
    viewerFailed: viewer.isError,
    review: {
      reloadAnalysis: review.reloadAnalysis,
      draftRefreshing: review.analysis.isFetching,
      projectFailed: review.project.isError,
      projectRefreshing: review.project.isFetching,
      schemaFailed: review.schema.isError,
      notice: review.notice,
      hasError: review.hasError,
      issues: review.issues,
      receiptReady: review.receiptReady,
      furthestStep: review.furthestStep,
      saving: review.save.isPending,
      saveError:
        review.save.isError && review.issues.length === 0
          ? review.notice
          : undefined,
    },
    confirmationDialog: {
      open: confirmation.confirmationOpen,
      decision: confirmation.confirmation,
      busy: review.busy,
      revisionChanged: confirmation.revisionChanged,
      blocked: confirmation.confirmationBlocked,
      onClose: confirmation.closeConfirmation,
      onSubmit: confirmation.commitConfirmation,
    },
    status: {
      projectId,
      viewerName: viewer.data?.name,
      name,
      projectUrl,
      currentDraft: project?.currentAnalysisId,
      currentJob: project?.currentJobId,
      sourceKeys: project?.sources.map(({ id }) => id),
      status: snapshot?.status,
      draftClosed: draftClosed && !!project,
      notReady,
      approval: review.approval,
      canceled: review.canceled,
      draftFailed: review.analysis.isError,
      analysisFetched: review.analysis.isFetchedAfterMount,
      reloadAnalysis: review.reloadAnalysis,
    },
    refreshUnavailable,
    showStatus,
    retryAccount: () => void viewer.refetch(),
    retryProject: () => void review.project.refetch(),
    retrySchema: () => void review.schema.refetch(),
    editing: { ...editor, blocked: editBlocked },
  };
}
