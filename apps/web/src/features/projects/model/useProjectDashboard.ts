"use client";

import { analysisKeys } from "@/features/analysis/model/analysisQueries";
import {
  activeVersionOptions,
  collectionJobOptions,
  collectionJobsOptions,
  collectionKeys,
} from "./collectionQueries";
import { useCollectionService } from "./collectionServices";
import {
  projectDetailKey,
  projectRecordsKey,
  projectScopeKey,
} from "./projectQueries";
import { useProjectService } from "./projectServices";

import { ApiError } from "@/shared/types/ApiError";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { useEffect, useRef } from "react";
import type { ProjectJob } from "../types/collection";
import type { ProjectDetails } from "../types/projectApi";
import { jobFinished, sourceAttention } from "./collectionStatus";
import { canStartInitialAnalysis } from "./projectCreation";
import { dashboardHref, type DashboardView } from "./projectLinks";
import { useProjectDetails } from "./useProjectDetails";
import { useInitialAnalysisStart } from "./useProjects";
import { useRecheckReceipt } from "./useRecheckReceipt";

export type { DashboardView } from "./projectLinks";

function requestUnconfirmed(error: unknown) {
  return (
    error instanceof ApiError &&
    error.kind !== "canceled" &&
    (error.status === undefined || error.status === 408 || error.status >= 500)
  );
}

function resourceUnavailable(error: unknown) {
  return (
    error instanceof ApiError &&
    (error.status === 401 || error.status === 403 || error.status === 404)
  );
}

export { dashboardHref } from "./projectLinks";

export function useProjectDashboard(
  projectId: string,
  view: DashboardView,
  userId?: string,
) {
  const projectService = useProjectService();
  const { start } = useInitialAnalysisStart(projectService, userId);
  const service = useCollectionService();
  const client = useQueryClient();
  const router = useRouter();
  const rootKey = projectScopeKey(projectId);
  const project = useProjectDetails(projectId, ({ state }) =>
    state.status === "error" ? false : 8_000,
  );
  const source = project.data?.sources.find(
    (item) => item.id === view.sourceId,
  );
  const { receipt, remember } = useRecheckReceipt(
    projectId,
    source?.id,
    userId,
  );
  const activeVersion = useQuery({
    ...activeVersionOptions(service, projectId),
    enabled: project.isSuccess,
    refetchInterval: (query) =>
      query.state.status === "error" ? false : 8_000,
  });
  const jobs = useQuery({
    ...collectionJobsOptions(service, projectId, view.sourceId),
    enabled: project.isSuccess && (!view.sourceId || !!source),
  });
  const historyUnavailable = resourceUnavailable(jobs.error);
  const sourceHistoryUnavailable = !!view.sourceId && historyUnavailable;
  const jobId = view.jobId ?? receipt?.jobId;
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
  const collect = useMutation({
    mutationFn: (sourceId?: string) => service.collect(projectId, sourceId),
    onSuccess: (id) => {
      router.push(dashboardHref(projectId, { jobId: id }));
      void refresh();
    },
    onError: refreshAfterUnconfirmedRequest,
  });
  const recheck = useMutation({
    mutationFn: (sourceId: string) => service.recheck(projectId, sourceId),
    onSuccess: (ids, sourceId) => {
      remember(sourceId, ids);
      router.push(dashboardHref(projectId, { ...ids, sourceId }));
      void refresh();
    },
    onError: refreshAfterUnconfirmedRequest,
  });
  const refreshedJobs = useRef(new Set<string>());
  const finished = job.data && jobFinished(job.data);
  useEffect(() => {
    if (!finished || !jobId || refreshedJobs.current.has(jobId)) return;
    refreshedJobs.current.add(jobId);
    void client.invalidateQueries({
      queryKey: projectDetailKey(projectId),
    });
    void client.invalidateQueries({
      queryKey: collectionKeys.jobs(projectId),
    });
    void client.invalidateQueries({
      queryKey: collectionKeys.activeVersion(projectId),
    });
    void client.invalidateQueries({
      queryKey: analysisKeys.activeSchema(projectId),
    });
    void client.invalidateQueries({
      queryKey: projectRecordsKey(projectId),
    });
    void client.invalidateQueries({
      queryKey: analysisKeys.samples(projectId),
    });
  }, [client, finished, jobId, projectId]);
  const recheckUnavailable =
    job.error instanceof ApiError && job.error.status === 404;
  const initialAnalysis =
    project.data && canStartInitialAnalysis(project.data)
      ? { pending: start.isPending, start: () => start.mutate(projectId) }
      : undefined;
  const recheckView = {
    analysisId: view.jobId ? view.analysisId : receipt?.analysisId,
    pending: !!jobId && !recheckUnavailable && !finished,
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
          jobs: visibleJobs,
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
    current && view.jobId
      ? {
          projectId,
          job: job.data,
          sources: current.sources,
          failed: job.isError,
          retry: () => void job.refetch(),
        }
      : undefined;
  const overviewPanel = current
    ? {
        project: current,
        jobs: visibleJobs,
        loadingJobs: jobs.isPending,
        failedJobs: jobs.isError,
        retryJobs: () => void jobs.refetch(),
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
