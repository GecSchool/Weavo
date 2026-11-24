"use client";

import { useCollectionRequests } from "./useCollectionRequests";
import {
  isCanceledRequest,
  isHttpStatus,
  isTransientReadError,
} from "@/shared/model/apiFailure";
import { useActiveProjectVersion } from "./useActiveProjectVersion";
import { useProjectPageContext } from "./projectPageContext";
import { analysisKeys } from "@/features/analysis/model/analysisQueries";
import {
  collectionJobOptions,
  collectionJobsOptions,
  collectionKeys,
} from "./collectionQueries";
import { useCollectionService } from "./collectionServices";
import {
  activeSchemaKey,
  projectDetailKey,
  projectRecordsKey,
  projectScopeKey,
} from "./projectQueries";
import { useProjectService } from "./projectServices";

import { ApiError } from "@/shared/types/ApiError";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useRef } from "react";
import type { ProjectJob } from "../types/collection";
import type { ProjectDetails } from "../types/projectApi";
import {
  jobFinished,
  sourceAttention,
  sourceCollectionDetailState,
} from "./collectionStatus";
import { canStartInitialAnalysis } from "./projectCreation";
import { type DashboardView } from "./projectLinks";
import { useInitialAnalysisStart } from "./useProjects";
import { useRecheckReceipt } from "./useRecheckReceipt";

export type { DashboardView } from "./projectLinks";

function requestUnconfirmed(error: unknown) {
  return (
    error instanceof ApiError &&
    !isCanceledRequest(error) &&
    (error.status === undefined ||
      isHttpStatus(error, 408) ||
      isTransientReadError(error))
  );
}

export { dashboardHref } from "./projectLinks";

export function useProjectDashboard(
  projectId: string,
  view: DashboardView,
  userId: string | undefined,
  checkingAccount: boolean,
) {
  const projectService = useProjectService();
  const { start, startAndNavigate } = useInitialAnalysisStart(
    projectService,
    userId,
  );
  const service = useCollectionService();
  const client = useQueryClient();
  const rootKey = projectScopeKey(projectId);
  const showTask = !!view.jobId && !view.sourceId;
  const showOverview = !view.jobId && !view.sourceId;
  const { project } = useProjectPageContext();
  const source = project.data?.sources.find(
    (item) => item.id === view.sourceId,
  );
  const { receipt, remember } = useRecheckReceipt(
    projectId,
    source?.id,
    userId,
  );
  const activeVersion = useActiveProjectVersion(
    projectId,
    project.isSuccess && !showTask,
    true,
  );
  const jobs = useQuery({
    ...collectionJobsOptions(service, projectId, view.sourceId),
    enabled: project.isSuccess && (showOverview || !!source),
  });
  const historyUnavailable = isHttpStatus(jobs.error, 401, 403, 404);
  const sourceHistoryUnavailable = !!view.sourceId && historyUnavailable;
  const serverRecheck = source?.currentRecheck;
  const routeRecheck = view.jobId
    ? { jobId: view.jobId, analysisId: view.analysisId }
    : undefined;
  const currentRecheck =
    serverRecheck ??
    routeRecheck ??
    (serverRecheck === undefined ? receipt : undefined);
  const jobId = currentRecheck?.jobId;
  const job = useQuery({
    ...collectionJobOptions(service, projectId, jobId),
    enabled: project.isSuccess && !sourceHistoryUnavailable && !!jobId,
  });
  const refresh = () => client.invalidateQueries({ queryKey: rootKey });
  const refreshActivity = () => {
    void project.refetch({ cancelRefetch: false });
    void jobs.refetch({ cancelRefetch: false });
  };
  const refreshAfterUnconfirmedRequest = (error: Error) => {
    if (requestUnconfirmed(error)) refreshActivity();
  };
  const { collect, recheck } = useCollectionRequests(
    service,
    projectId,
    (sourceId, recheck) => {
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
  useEffect(() => {
    if (!finished || !jobId || refreshedJobs.current.has(jobId)) return;
    refreshedJobs.current.add(jobId);
    const keys = [
      projectDetailKey(projectId),
      collectionKeys.jobs(projectId),
      activeSchemaKey(projectId),
      projectRecordsKey(projectId),
      analysisKeys.samples(projectId),
    ];
    for (const queryKey of keys) void client.invalidateQueries({ queryKey });
  }, [client, finished, jobId, projectId]);
  const recheckUnavailable =
    job.error instanceof ApiError && job.error.status === 404;
  const initialAnalysis =
    showOverview && project.data && canStartInitialAnalysis(project.data)
      ? { pending: start.isPending, start: () => startAndNavigate(projectId) }
      : undefined;
  const recheckView = {
    analysisId: currentRecheck?.analysisId,
    pending:
      serverRecheck !== undefined
        ? serverRecheck !== null
        : !!jobId && !recheckUnavailable && !finished,
    failed: !!jobId && job.isError,
  };
  const visibleJobs = historyUnavailable ? [] : (jobs.data ?? []);
  const refreshingActivity = project.isFetching || jobs.isFetching;
  const version = activeVersion.data;
  const recheckErrorForSource = recheck.variables === source?.id;
  const current = project.data;
  const sourceUnavailable =
    !!view.sourceId && (!source || sourceHistoryUnavailable);
  const sourcePanel =
    current && source && !sourceUnavailable
      ? {
          projectId,
          source,
          details: sourceCollectionDetailState(
            visibleJobs,
            source,
            job.data,
            recheckView.pending,
            jobs.isError,
            checkingAccount,
          ),
          failed: jobs.isError,
          loading: jobs.isPending,
          retry: () => void jobs.refetch(),
          request: () => recheck.mutate(source.id),
          requestFailed: recheck.isError && recheckErrorForSource,
          requestUnconfirmed:
            requestUnconfirmed(recheck.error) && recheckErrorForSource,
          refreshActivity,
          refreshingActivity,
          rechecking: recheck.isPending,
          activeVersion: activeVersion.isSuccess ? version : undefined,
          recheckJob: job.data,
          recheckPending: recheckView.pending,
          analysisId: recheckView.analysisId,
          recheckStatusFailed: recheckView.failed,
          retryRecheckStatus: () => void job.refetch(),
        }
      : undefined;
  const taskPanel =
    current && showTask
      ? {
          projectId,
          job: job.data,
          sources: current.sources,
          failed: job.isError,
          retry: () => void job.refetch(),
        }
      : undefined;
  const overviewPanel =
    current && showOverview
      ? {
          project: current,
          jobs: visibleJobs,
          loadingJobs: jobs.isPending,
          failedJobs: jobs.isError,
          retryJobs: () => void jobs.refetch(),
          loadingVersion: activeVersion.isPending,
          version: activeVersion.isError
            ? "Unavailable"
            : version != null
              ? `v${version}`
              : "—",
          collecting: collect.isPending,
          collect: (id?: string) => collect.mutate(id),
          collectionUnconfirmed:
            !initialAnalysis && requestUnconfirmed(collect.error),
          refreshActivity,
          refreshingActivity,
          initialAnalysis,
          failure: initialAnalysis ? start.error : collect.error,
          ...projectOverviewState(
            current,
            visibleJobs,
            initialAnalysis ? start.error : collect.error,
          ),
        }
      : undefined;

  return {
    projectFailed: project.isError,
    projectReady: !!current,
    retryProject: () => void project.refetch(),
    sourceUnavailable,
    refreshSource: source ? refreshActivity : undefined,
    sourcePanel,
    taskPanel,
    overviewPanel,
  };
}

export function projectOverviewState(
  project: ProjectDetails,
  jobs: ProjectJob[],
  failure: Error | null,
) {
  const noActiveSources =
    failure instanceof ApiError &&
    failure.status === 409 &&
    failure.code === "NO_ACTIVE_SOURCES";
  const attention = sourceAttention(project.sources, jobs);
  return { noActiveSources, attention };
}
