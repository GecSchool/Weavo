import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useRef } from "react";
import {
  isHttpStatus,
  isTransientReadError,
  mayHaveApplied,
} from "@/shared/model/apiFailure";
import { ApiError } from "@/shared/types/ApiError";
import { analysisKeys } from "@/features/analysis/model/analysisQueries";
import type { ProjectDetails, ProjectSource } from "../types/projectApi";
import { collectionJobOptions, collectionKeys } from "./collectionQueries";
import type { CollectionService } from "../types/collection";
import { jobFinished } from "./collectionJobLifecycle";
import {
  activeSchemaKey,
  projectDetailKey,
  projectRecordsKey,
} from "./projectQueries";
import type { DashboardView } from "./projectLinks";
import { useRecheckReceipt } from "./useRecheckReceipt";
import { useCollectionRequests } from "./useCollectionRequests";

export function requestUnconfirmed(error: unknown) {
  return (
    error instanceof ApiError &&
    mayHaveApplied(error) &&
    (error.status === undefined ||
      isHttpStatus(error, 408) ||
      isTransientReadError(error))
  );
}

export function useDashboardRecheck({
  service,
  projectId,
  currentJobId,
  view,
  source,
  userId,
  projectReady,
  sourceHistoryUnavailable,
  refreshActivity,
}: {
  service: CollectionService;
  projectId: string;
  currentJobId?: string | null;
  view: DashboardView;
  source: ProjectSource | undefined;
  userId: string | undefined;
  projectReady: boolean;
  sourceHistoryUnavailable: boolean;
  refreshActivity: () => void;
}) {
  const client = useQueryClient();
  const { receipt, remember } = useRecheckReceipt(
    projectId,
    source?.id,
    userId,
  );
  const serverRecheck = source?.currentRecheck;
  const routeRecheck =
    view.sourceId && view.jobId
      ? { jobId: view.jobId, analysisId: view.analysisId }
      : undefined;
  const currentRecheck =
    serverRecheck ??
    routeRecheck ??
    (serverRecheck === undefined ? receipt : undefined);
  const jobId = view.sourceId ? currentRecheck?.jobId : view.jobId;
  const job = useQuery({
    ...collectionJobOptions(service, projectId, jobId),
    enabled: projectReady && !sourceHistoryUnavailable && !!jobId,
  });
  const refresh = async () => {
    await Promise.all([
      client.invalidateQueries({
        queryKey: projectDetailKey(projectId),
        exact: true,
      }),
      client.invalidateQueries({ queryKey: collectionKeys.jobs(projectId) }),
    ]);
  };
  const refreshAfterUnconfirmedRequest = (error: Error) => {
    if (requestUnconfirmed(error)) refreshActivity();
  };
  const trackedJobs = useRef(new Set<string>());
  const { collect, recheck } = useCollectionRequests(
    service,
    projectId,
    (id) => {
      trackedJobs.current.add(id);
    },
    (sourceId, recheck) => {
      trackedJobs.current.add(recheck.jobId);
      remember(sourceId, recheck);
      client.setQueryData<ProjectDetails>(
        projectDetailKey(projectId),
        (current) =>
          current
            ? {
                ...current,
                sources: current.sources.map((source) =>
                  source.id === sourceId && source.currentRecheck !== undefined
                    ? { ...source, currentRecheck: recheck }
                    : source,
                ),
              }
            : current,
      );
    },
    refresh,
    refreshAfterUnconfirmedRequest,
  );
  const refreshedJobs = useRef(new Set<string>());
  const finished = job.data && jobFinished(job.data);
  const trackingRecheck =
    !!jobId &&
    (serverRecheck?.jobId === jobId ||
      (receipt?.jobId === jobId && serverRecheck === undefined));
  const isCurrentJob = !!jobId && jobId === currentJobId;
  useEffect(() => {
    if (!jobId || refreshedJobs.current.has(jobId)) return;
    if (
      (finished === false && (!view.sourceId || serverRecheck !== null)) ||
      isCurrentJob
    )
      trackedJobs.current.add(jobId);
    if (!finished || (!trackingRecheck && !trackedJobs.current.has(jobId)))
      return;

    trackedJobs.current.delete(jobId);
    refreshedJobs.current.add(jobId);
    const keys = [
      projectDetailKey(projectId),
      collectionKeys.jobs(projectId),
      activeSchemaKey(projectId),
      projectRecordsKey(projectId),
      analysisKeys.samples(projectId),
    ];
    for (const queryKey of keys) void client.invalidateQueries({ queryKey });
  }, [
    client,
    finished,
    isCurrentJob,
    jobId,
    projectId,
    serverRecheck,
    trackingRecheck,
    view.sourceId,
  ]);
  const recheckUnavailable =
    job.error instanceof ApiError && job.error.status === 404;
  const recheckView = {
    analysisId: currentRecheck?.analysisId,
    pending:
      serverRecheck !== undefined
        ? serverRecheck !== null
        : !!jobId && !recheckUnavailable && !finished,
    failed: !!jobId && job.isError,
  };
  return { job, collect, recheck, recheckView };
}
