"use client";

import { useDraftJobs } from "./useDraftJobs";
import { isHttpStatus } from "@/shared/model/apiFailure";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { useProjectDetails } from "@/features/projects/model/useProjectDetails";
import {
  projectScopeKey,
  projectsKey,
} from "@/features/projects/model/projectQueries";
import { ApiError } from "@/shared/types/ApiError";
import {
  activeSchemaOptions,
  analysisDraftOptions,
  publishedSamplesOptions,
} from "./analysisQueries";
import { useAnalysisServices } from "./analysisServices";
import type {
  CandidateChanges,
  CandidateIssue,
  SourceChange,
} from "../types/analysis";
import { useDraftReceipt } from "./useDraftReceipt";

export const reviewSteps = [
  "Sources",
  "Common fields",
  "Collection rules",
  "Samples",
  "Review & approve",
] as const;

export function usePublishedSamples(
  projectId: string,
  version: number | undefined,
  open: boolean,
) {
  const services = useAnalysisServices();
  return useQuery(publishedSamplesOptions(services, projectId, version, open));
}

function conflict(error: unknown) {
  return isHttpStatus(error, 409);
}

function candidateIssues(error: unknown): CandidateIssue[] {
  if (!(error instanceof ApiError) || error.code !== "INVALID_CANDIDATE")
    return [];
  const entries: unknown = error.details?.errors;
  if (!Array.isArray(entries)) return [];
  return entries.filter(
    (entry: unknown): entry is CandidateIssue =>
      entry !== null &&
      typeof entry === "object" &&
      "path" in entry &&
      typeof entry.path === "string" &&
      "message" in entry &&
      typeof entry.message === "string" &&
      entry.message.trim() !== "",
  );
}

export function useAnalysisReview(
  projectId: string,
  analysisId: string,
  userId?: string,
) {
  const services = useAnalysisServices();
  const queryClient = useQueryClient();
  const service = services.draft(projectId, analysisId);
  const draftOptions = analysisDraftOptions(service, projectId, analysisId);

  const [step, setStep] = useState(0);
  const draftReceipt = useDraftReceipt(userId, projectId, analysisId);
  const { receipt, update, ready: receiptReady } = draftReceipt;
  const {
    approvalJobId: approval,
    sourceJobs,
    addedSourceIds,
    removals: requestedRemovals,
  } = receipt;
  const [canceled, setCanceled] = useState(false);
  const [notice, setNotice] = useState("");

  const analysis = useQuery({
    ...draftOptions,
    refetchInterval: ({ state }) =>
      !approval &&
      !canceled &&
      state.status !== "error" &&
      (state.data?.status === "RUNNING" ||
        state.data?.validation_status === "PENDING" ||
        receipt.minRevision > (state.data?.candidate_revision ?? 0))
        ? 1_500
        : false,
  });
  const project = useProjectDetails(projectId);
  const schema = useQuery({
    ...activeSchemaOptions(services, projectId),
    enabled: analysis.data?.status === "READY" && !!project.data,
  });
  const {
    retries,
    reloadAnalysis,
    requireRevision,
    trackJob,
    revisionIsCurrent,
  } = useDraftJobs(service, projectId, analysis, draftReceipt);

  function refreshConflict(error: unknown, revision: number) {
    if (error instanceof ApiError && error.code === "REVISION_CONFLICT") {
      const reported = error.details?.current_revision;
      requireRevision(
        typeof reported === "number" && Number.isSafeInteger(reported)
          ? Math.max(revision + 1, reported)
          : revision + 1,
      );
    }
    reloadAnalysis();
  }

  function refreshProject() {
    void queryClient.invalidateQueries({ queryKey: projectsKey, exact: true });
    void queryClient.invalidateQueries({
      queryKey: projectScopeKey(projectId),
    });
  }

  const save = useMutation({
    mutationFn: ({
      revision,
      changes,
    }: {
      revision: number;
      changes: CandidateChanges;
    }) => service.save(revision, changes),
    onSuccess: ({ revision, validation }) => {
      requireRevision(revision);
      setNotice(
        validation === "PENDING"
          ? "Draft saved. Rechecking the affected sources…"
          : "Draft saved.",
      );
      void analysis.refetch();
    },
    onError: (error, { revision }) => {
      setNotice(
        conflict(error)
          ? "The draft changed. Review the latest revision before saving again."
          : candidateIssues(error).length
            ? "Review the settings rejected by validation."
            : error instanceof ApiError && error.status === 422
              ? error.message
              : "The draft could not be saved.",
      );
      refreshConflict(error, revision);
    },
  });
  const changeSource = useMutation({
    mutationFn: ({
      revision,
      change,
    }: {
      revision: number;
      change: SourceChange;
    }) => service.changeSource(revision, change),
    onSuccess: (receipt) => {
      if (receipt.kind === "add") {
        trackJob(receipt.sourceId, receipt.jobId, {
          addition: receipt.revision,
        });
        setNotice("Source added to the draft. Waiting for analysis.");
      } else {
        update((previous) => ({
          ...previous,
          minRevision: Math.max(previous.minRevision, receipt.revision),
          removals: [...new Set([...previous.removals, receipt.sourceId])],
        }));
        setNotice(
          "Source removal added to the draft. Published data is unchanged.",
        );
      }
      refreshProject();
    },
    onError: (error, { revision }) => {
      if (error instanceof ApiError && error.code === "REVISION_CONFLICT") {
        refreshConflict(error, revision);
        setNotice(
          "The draft changed. Review the latest revision and submit the source change again.",
        );
      } else {
        setNotice(
          "The source change could not be confirmed. Check the draft before trying again.",
        );
      }
      refreshProject();
    },
  });
  const retry = useMutation({
    mutationFn: ({ sourceId }: { sourceId: string; revision: number }) =>
      service.retry(sourceId),
    onSuccess: (jobId, { sourceId, revision }) => {
      trackJob(sourceId, jobId, { retry: revision });
      setNotice("Source retry received.");
    },
    onError: () => setNotice("The source retry could not be requested."),
  });
  const approve = useMutation({
    mutationFn: async (revision: number) => {
      const { data: current } = await project.refetch({ throwOnError: true });
      if (current?.currentAnalysisId !== analysisId) {
        throw new Error("This analysis is no longer the current draft.");
      }
      return service.approve(revision);
    },
    onSuccess: (jobId) => {
      update((previous) => ({ ...previous, approvalJobId: jobId }));
      refreshProject();
    },
    onError: (error, revision) => {
      setNotice(
        conflict(error)
          ? "The draft changed before approval. Review the latest revision."
          : "The approval could not be confirmed. Check the draft and validation status.",
      );
      refreshConflict(error, revision);
      refreshProject();
    },
  });
  const cancel = useMutation({
    mutationFn: (revision: number) => service.cancel(revision),
    onSuccess: () => {
      setCanceled(true);
      refreshProject();
    },
    onError: (error, revision) => {
      setNotice("The draft could not be canceled. Check its current revision.");
      refreshConflict(error, revision);
    },
  });

  return {
    project,
    schema,
    analysis,
    reloadAnalysis,
    receiptReady,
    step,
    setStep,
    notice,
    setNotice,
    approval,
    canceled,
    retries,
    save,
    issues: candidateIssues(save.error),
    changeSource,
    addedSourceIds,
    requestedRemovals,
    retry,
    approve,
    cancel,
    busy:
      save.isPending ||
      changeSource.isPending ||
      retry.isPending ||
      approve.isPending ||
      cancel.isPending,
    retryRunning: sourceJobs.length > 0,
    draftCurrent: revisionIsCurrent,
    hasError:
      save.isError ||
      changeSource.isError ||
      retry.isError ||
      approve.isError ||
      cancel.isError,
  };
}
