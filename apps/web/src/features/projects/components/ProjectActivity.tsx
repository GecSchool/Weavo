"use client";

import { Fragment, type ReactNode } from "react";
import { useProjectPageContext } from "../model/projectPageContext";
import { LoadingNotice } from "@/shared/components/LoadingNotice";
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
  const dashboard = useProjectDashboard(projectId, view, viewer.data?.userId);
  return (
    <ProjectActivityContext.Provider
      value={{ ...dashboard, checkingAccount: viewer.isPending }}
    >
      <div className="max-w-workspace-content">
        {dashboard.projectFailed ? (
          <RetryNotice
            text="We couldn’t load this project."
            retry={dashboard.retryProject}
          />
        ) : !dashboard.projectReady ? (
          <LoadingNotice>Loading project…</LoadingNotice>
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
