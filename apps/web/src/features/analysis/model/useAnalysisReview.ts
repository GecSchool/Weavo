"use client";

import {
  useMutation,
  useQueries,
  useQuery,
  useQueryClient,
} from "@tanstack/react-query";
import { useCallback, useEffect, useState } from "react";
import { useWebRuntime } from "@/features/auth/model/AuthProvider";
import { projectsKey } from "@/features/projects/model/useProjects";
import { createProjectService } from "@/features/projects/services/projectService";
import { ApiError } from "@/shared/types/ApiError";
import {
  createAnalysisService,
  loadPublishedSamples,
} from "../services/analysisService";
import type { CandidateChanges, CandidateIssue } from "../types/analysis";
import { useDraftReceipt } from "./useDraftReceipt";

const terminalJobs = new Set([
  "SUCCEEDED",
  "PARTIAL",
  "FAILED",
  "SKIPPED",
  "CANCELLED",
]);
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
  const { clients } = useWebRuntime();
  return useQuery({
    queryKey: ["projects", projectId, "published-samples", version],
    enabled: open && version !== undefined,
    queryFn: ({ signal }) =>
      version === undefined
        ? Promise.resolve([])
        : loadPublishedSamples(clients.data, projectId, version, signal),
  });
}

function conflict(error: unknown) {
  return error instanceof ApiError && error.status === 409;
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
  const { clients } = useWebRuntime();
  const queryClient = useQueryClient();
  const service = createAnalysisService(clients.control, projectId, analysisId);
  const projectService = createProjectService(clients.control);
  const queryKey = ["projects", projectId, "analysis", analysisId] as const;
  const [step, setStep] = useState(0);
  const {
    receipt,
    update,
    ready: receiptReady,
  } = useDraftReceipt(userId, projectId, analysisId);
  const {
    approvalJobId: approval,
    sourceJobs,
    addedSourceIds,
    removals: requestedRemovals,
  } = receipt;
  const [canceled, setCanceled] = useState(false);
  const [notice, setNotice] = useState("");

  const analysis = useQuery({
    queryKey,
    queryFn: ({ signal }) => service.get(signal),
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
  const project = useQuery({
    queryKey: ["projects", projectId, "detail"],
    queryFn: ({ signal }) => projectService.get(projectId, signal),
  });
  const schema = useQuery({
    queryKey: ["projects", projectId, "schema"],
    queryFn: ({ signal }) => service.activeSchema(signal),
    enabled: analysis.data?.status === "READY" && !!project.data,
  });
  const jobResults = useQueries({
    queries: sourceJobs.map(({ jobId }) => ({
      queryKey: ["projects", projectId, "job", jobId],
      queryFn: ({ signal }: { signal: AbortSignal }) =>
        service.jobStatus(jobId, signal),
      refetchInterval: (query: {
        state: { data: string | undefined; status: string };
      }) =>
        query.state.status === "error" ||
        (query.state.data && terminalJobs.has(query.state.data))
          ? false
          : 1_500,
    })),
  });
  const retries = sourceJobs.map((job, index) => {
    const query = jobResults[index];
    return {
      ...job,
      result: query.data,
      error: query.isError,
      settled: query.isSuccess && terminalJobs.has(query.data),
      refresh: () => void query.refetch(),
    };
  });
  const finished = retries.filter(({ settled }) => settled);
  const terminal = JSON.stringify(finished.map(({ jobId }) => jobId));
  const requiredRetryRevision = Math.max(
    0,
    ...finished.map(({ result, retryRevision }) =>
      retryRevision !== undefined &&
      (result === "SUCCEEDED" || result === "PARTIAL")
        ? retryRevision + 1
        : 0,
    ),
  );
  const { refetch } = analysis;
  const currentRevision = analysis.data?.candidate_revision ?? 0;
  const revisionIsCurrent =
    currentRevision >= Math.max(receipt.minRevision, requiredRetryRevision);
  const reloadAnalysis = useCallback(() => {
    const jobs = new Set<string>(JSON.parse(terminal));
    void refetch().then(({ data, isSuccess }) => {
      if (!isSuccess || !data || !jobs.size) return;
      update((previous) =>
        data.candidate_revision <
        Math.max(previous.minRevision, requiredRetryRevision)
          ? previous
          : {
              ...previous,
              sourceJobs: previous.sourceJobs.filter(
                ({ jobId }) => !jobs.has(jobId),
              ),
            },
      );
    });
  }, [refetch, requiredRetryRevision, terminal, update]);
  useEffect(() => {
    if (terminal === "[]") return;
    if (requiredRetryRevision > receipt.minRevision) {
      update((previous) => ({
        ...previous,
        minRevision: Math.max(previous.minRevision, requiredRetryRevision),
      }));
      reloadAnalysis();
    } else if (revisionIsCurrent) {
      reloadAnalysis();
    }
  }, [
    receipt.minRevision,
    reloadAnalysis,
    requiredRetryRevision,
    revisionIsCurrent,
    terminal,
    update,
  ]);

  function requireRevision(revision: number) {
    update((previous) => ({
      ...previous,
      minRevision: Math.max(previous.minRevision, revision),
    }));
  }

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

  function trackJob(
    sourceId: string,
    jobId: string,
    revisions: { addition?: number; retry?: number },
  ) {
    update((previous) => ({
      ...previous,
      minRevision: Math.max(previous.minRevision, revisions.addition ?? 0),
      addedSourceIds:
        revisions.addition === undefined
          ? previous.addedSourceIds
          : [...new Set([...previous.addedSourceIds, sourceId])],
      sourceJobs: [
        ...previous.sourceJobs.filter((item) => item.sourceId !== sourceId),
        { sourceId, jobId, retryRevision: revisions.retry },
      ],
    }));
  }

  function refreshProject() {
    void queryClient.invalidateQueries({ queryKey: projectsKey });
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
    addedSourceIds,
    requestedRemovals,
    retry,
    approve,
    cancel,
    busy:
      save.isPending ||
      retry.isPending ||
      approve.isPending ||
      cancel.isPending,
    retryRunning: sourceJobs.length > 0,
    draftCurrent: revisionIsCurrent,
    hasError:
      save.isError || retry.isError || approve.isError || cancel.isError,
  };
}
