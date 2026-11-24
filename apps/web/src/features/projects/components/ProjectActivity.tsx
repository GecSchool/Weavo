"use client";

import { Fragment, type ReactNode } from "react";
import { useProjectPageContext } from "../model/projectPageContext";
import { LoadingPlaceholder } from "@/shared/components/LoadingPlaceholder";
import { LoadingTable } from "@/shared/components/LoadingTable";
import { Skeleton } from "@/shared/components/ui/Skeleton";
import { RetryNotice } from "@/shared/components/RetryNotice";
import { dashboardTitle, muted } from "@/shared/components/workspaceStyles";
import { ProjectActivityContext } from "../model/projectActivityContext";
import {
  useProjectDashboard,
  type DashboardView,
} from "../model/useProjectDashboard";
import { BackToDashboard } from "./BackToDashboard";

export function ProjectActivity({
  projectId,
  view,
  overview,
  source,
  task,
}: {
  projectId: string;
  view: DashboardView;
  overview: ReactNode;
  source: ReactNode;
  task: ReactNode;
}) {
  const { viewer } = useProjectPageContext();
  const dashboard = useProjectDashboard(
    projectId,
    view,
    viewer.data?.userId,
    viewer.isPending,
  );
  return (
    <ProjectActivityContext.Provider value={dashboard}>
      <div className="max-w-workspace-content">
        {dashboard.projectFailed ? (
          <RetryNotice
            text="We couldn’t load this project."
            retry={dashboard.retryProject}
          />
        ) : !dashboard.projectReady ? (
          <div className="grid gap-6">
            <LoadingPlaceholder label="Loading project…">
              <div className="grid gap-4 sm:grid-cols-3">
                <Skeleton className="h-8 sm:col-span-3 sm:w-1/3" />
                <Skeleton className="h-16" />
                <Skeleton className="h-16" />
                <Skeleton className="h-16" />
              </div>
            </LoadingPlaceholder>
            <div aria-hidden="true">
              <LoadingTable label="Loading source summary…" columns={4} />
            </div>
          </div>
        ) : dashboard.sourceUnavailable ? (
          <div className="grid gap-4">
            <BackToDashboard projectId={projectId} />
            <h1 className={dashboardTitle}>Source unavailable</h1>
            {dashboard.refreshSource ? (
              <RetryNotice
                text="This source is unavailable in this project."
                retry={dashboard.refreshSource}
              />
            ) : (
              <p className={muted} role="alert">
                This source is unavailable in this project.
              </p>
            )}
          </div>
        ) : dashboard.sourcePanel ? (
          <Fragment key={dashboard.sourcePanel.source.id}>{source}</Fragment>
        ) : dashboard.taskPanel ? (
          task
        ) : (
          overview
        )}
      </div>
    </ProjectActivityContext.Provider>
  );
}
