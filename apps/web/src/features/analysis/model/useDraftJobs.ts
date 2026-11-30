import { isHttpStatus } from "@/shared/model/apiFailure";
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
  const missing = JSON.stringify(
    sourceJobs
      .filter(
        ({ retryRevision }, index) =>
          retryRevision !== undefined &&
          isHttpStatus(jobResults[index].error, 404),
      )
      .map(({ jobId }) => jobId),
  );
  const finished = sourceJobs.flatMap((job, index) => {
    const query = jobResults[index];
    return query.isSuccess && terminalJobs.has(query.data)
      ? [{ ...job, result: query.data }]
      : [];
  });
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
    const missingJobs = new Set<string>(JSON.parse(missing));
    void refetch().then(({ data, isSuccess }) => {
      if (!isSuccess || !data || (!jobs.size && !missingJobs.size)) return;
      update((previous) => {
        if (
          data.candidate_revision <
          Math.max(previous.minRevision, requiredRetryRevision)
        )
          return previous;

        const remaining = previous.sourceJobs.filter(
          ({ jobId, sourceId, retryRevision }) => {
            if (jobs.has(jobId)) return false;
            if (
              !missingJobs.has(jobId) ||
              retryRevision === undefined ||
              data.candidate_revision <= retryRevision ||
              data.status !== "READY" ||
              data.validation_status !== "PASSED"
            )
              return true;
            // An older retry cannot change a newer validated revision.
            if (data.candidate?.excluded_project_source_ids.includes(sourceId))
              return false;
            return !data.sources.some(
              (source) =>
                source.project_source_id === sourceId &&
                source.status === "SUCCEEDED" &&
                source.error === null &&
                source.validation_revision === data.candidate_revision,
            );
          },
        );
        return remaining.length === previous.sourceJobs.length
          ? previous
          : { ...previous, sourceJobs: remaining };
      });
    });
  }, [missing, refetch, requiredRetryRevision, terminal, update]);
  useEffect(() => {
    if (terminal === "[]" && missing === "[]") return;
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
    missing,
    receipt.minRevision,
    reloadAnalysis,
    requiredRetryRevision,
    revisionIsCurrent,
    terminal,
    update,
  ]);

  const retries = sourceJobs.map((job, index) => {
    const query = jobResults[index];
    return {
      ...job,
      result: query.data,
      error: query.isError,
      settled: query.isSuccess && terminalJobs.has(query.data),
      refresh: () => {
        void query.refetch().then(({ error }) => {
          if (isHttpStatus(error, 404) && missing !== "[]") reloadAnalysis();
        });
      },
    };
  });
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
