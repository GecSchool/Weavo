import { useCallback, useEffect } from "react";
import { useQueries, type UseQueryResult } from "@tanstack/react-query";
import type { AnalysisDraftService, AnalysisSnapshot } from "../types/analysis";
import { analysisJobOptions } from "./analysisQueries";
import type { useDraftReceipt } from "./useDraftReceipt";

const terminalJobs = new Set([
  "SUCCEEDED",
  "PARTIAL",
  "FAILED",
  "SKIPPED",
  "CANCELLED",
]);

export function useDraftJobs(
  service: AnalysisDraftService,
  projectId: string,
  analysis: UseQueryResult<AnalysisSnapshot, Error>,
  { receipt, update }: ReturnType<typeof useDraftReceipt>,
) {
  const { sourceJobs } = receipt;
  const jobResults = useQueries({
    queries: sourceJobs.map(({ jobId }) => ({
      ...analysisJobOptions(service, projectId, jobId),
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

  return {
    retries,
    reloadAnalysis,
    requireRevision,
    trackJob,
    revisionIsCurrent,
  };
}
