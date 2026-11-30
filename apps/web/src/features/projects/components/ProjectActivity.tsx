"use client";

import { Fragment, type ReactNode } from "react";
import { useProjectPageContext } from "../model/projectPageContext";
import { RetryNotice } from "@/shared/components/RetryNotice";
import { pageTitle, muted } from "@/shared/components/workspaceStyles";
import { ProjectActivityContext } from "../model/projectActivityContext";
import {
  useProjectDashboard,
  type DashboardView,
} from "../model/useProjectDashboard";
import { BackToDashboard } from "./BackToDashboard";
import { CollectionTaskPending } from "./CollectionTaskPending";
import { SourceCollectionPending } from "./SourceCollectionPending";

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
        ) : !dashboard.projectReady && view.sourceId ? (
          <SourceCollectionPending projectId={projectId} />
        ) : !dashboard.projectReady && view.jobId ? (
          <CollectionTaskPending projectId={projectId} />
        ) : dashboard.sourceUnavailable ? (
          <div className="grid gap-4">
            <BackToDashboard projectId={projectId} />
            <h1 className={pageTitle}>Source unavailable</h1>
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
