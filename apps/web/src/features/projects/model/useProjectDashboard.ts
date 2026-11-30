"use client";

import { dashboardViewKind } from "./projectLinks";

import { requestUnconfirmed, useDashboardRecheck } from "./useDashboardRecheck";
import { isHttpStatus } from "@/shared/model/apiFailure";
import { useActiveProjectVersion } from "./useActiveProjectVersion";
import { useProjectPageContext } from "./projectPageContext";
import { collectionJobsOptions } from "./collectionQueries";
import { useCollectionService } from "./collectionServices";
import { useProjectService } from "./projectServices";

import { useQuery } from "@tanstack/react-query";
import { projectOverviewState } from "./projectOverviewState";
import { sourceCollectionDetailState } from "./sourceCollectionState";
import { canStartInitialAnalysis } from "./projectCreation";
import { type DashboardView } from "./projectLinks";
import { useInitialAnalysisStart } from "./useInitialAnalysisStart";

export type { DashboardView } from "./projectLinks";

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
  const viewKind = dashboardViewKind(view);
  const showTask = viewKind === "task";
  const showOverview = viewKind === "overview";
  const { project } = useProjectPageContext();
  const source = project.data?.sources.find(
    (item) => item.id === view.sourceId,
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
  const refreshActivity = () => {
    void project.refetch({ cancelRefetch: false });
    void jobs.refetch({ cancelRefetch: false });
  };
  const { job, collect, recheck, recheckView } = useDashboardRecheck({
    service,
    projectId,
    currentJobId: project.data?.currentJobId,
    view,
    source,
    userId,
    projectReady: project.isSuccess,
    sourceHistoryUnavailable,
    refreshActivity,
  });
  const initialAnalysis =
    showOverview && project.data && canStartInitialAnalysis(project.data)
      ? { pending: start.isPending, start: () => startAndNavigate(projectId) }
      : undefined;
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
          activeVersion: activeVersion.isSuccess ? version : undefined,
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
          ...projectOverviewState(
            current,
            visibleJobs,
            initialAnalysis ? start.error : collect.error,
            initialAnalysis !== undefined,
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
