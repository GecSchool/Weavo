"use client";

import { ProjectOverviewHeader } from "./ProjectOverviewHeader";

import { ProjectAttention } from "./ProjectAttention";

import { useContext } from "react";
import { ProjectActivityContext } from "../model/projectActivityContext";
import {
  muted,
  dashboardSectionTitle,
} from "@/shared/components/workspaceStyles";
import { readableDate } from "@/shared/model/readableDate";
import { RecentProjectTasks } from "./RecentProjectTasks";
import Link from "next/link";
import { taskResultLabel } from "../model/collectionStatus";
import { projectSectionHref } from "../model/projectLinks";
import { Metrics } from "./Metrics";
import { ProjectSourceRow } from "./ProjectSourceRow";
import { DashboardTextSkeleton } from "./skeletons/DashboardTextSkeleton";
import { ProjectSourceRowSkeleton } from "./skeletons/ProjectSourceRowSkeleton";
import { dashboardOverviewLayout, textLink } from "./collectionStyles";

const detailText = "m-0 text-body-xs-relaxed text-muted-foreground";

export function ProjectOverview({
  pendingLabel = "Loading project overview…",
}: {
  pendingLabel?: string;
}) {
  const overviewPanel = useContext(ProjectActivityContext)?.overviewPanel;
  const {
    project,
    jobs = [],
    version,
    activeVersion,
    loadingVersion,
    loadingJobs,
    failedJobs,
    retryJobs,
    collecting,
    collect,
    collectionUnconfirmed,
    refreshActivity,
    refreshingActivity,
    failureMessage,
    noActiveSources,
    attention = [],
    initialAnalysis,
  } = overviewPanel ?? {};
  return (
    <div className={dashboardOverviewLayout}>
      {!project && (
        <p className="sr-only" role="status">
          {pendingLabel}
        </p>
      )}
      <ProjectOverviewHeader
        projectId={project?.id}
        initialAnalysis={initialAnalysis}
        collecting={collecting}
        collect={collect}
        failureMessage={failureMessage}
        collectionUnconfirmed={collectionUnconfirmed}
        refreshActivity={refreshActivity}
        refreshingActivity={refreshingActivity}
        noActiveSources={noActiveSources}
      />
      {project && (attention.length > 0 || project.currentAnalysisId) && (
        <ProjectAttention
          project={project}
          attention={attention}
          activeVersion={activeVersion}
        />
      )}
      <section className="grid gap-3" aria-label="Project overview">
        <h2 className={`${dashboardSectionTitle} lg:py-1`}>Project overview</h2>
        <Metrics
          prominent
          values={[
            [
              "Last successful update",
              project ? (
                readableDate(project.lastSuccessAt)
              ) : (
                <DashboardTextSkeleton key="last-success" size="wide" />
              ),
            ],
            [
              "Active API version",
              !project || loadingVersion ? (
                <DashboardTextSkeleton key="version" size="compact" />
              ) : (
                version
              ),
            ],
            [
              "Recent activity",
              !project || loadingJobs ? (
                <DashboardTextSkeleton key="recent-activity" size="medium" />
              ) : jobs[0] ? (
                taskResultLabel(jobs[0])
              ) : (
                "—"
              ),
            ],
          ]}
        />
      </section>
      <section className="grid gap-3" aria-label="Sources">
        <div className="flex items-center justify-between gap-3 lg:py-1">
          <h2 className={dashboardSectionTitle}>Sources</h2>
          <span className={detailText}>Collection status by source</span>
        </div>
        {!project || project.sources.length ? (
          <ul className="m-0 grid list-none gap-3 p-0">
            {project ? (
              project.sources.map((source) => (
                <ProjectSourceRow
                  key={source.id}
                  projectId={project.id}
                  source={source}
                  disabled={!!collecting}
                  run={initialAnalysis ? undefined : () => collect?.(source.id)}
                />
              ))
            ) : (
              <>
                <ProjectSourceRowSkeleton />
                <ProjectSourceRowSkeleton />
              </>
            )}
          </ul>
        ) : (
          <div className="grid justify-items-start gap-2">
            <p className={muted}>No sources are connected yet.</p>
            {!noActiveSources && (
              <Link
                href={projectSectionHref(project.id, "settings")}
                className={textLink}
              >
                Manage sources
              </Link>
            )}
          </div>
        )}
        <p className="m-0 text-body-xs-relaxed text-muted-foreground">
          Scheduled collection runs per source. Manual requests do not change
          the schedule.
        </p>
      </section>
      <RecentProjectTasks
        projectId={project?.id}
        currentJobId={project?.currentJobId}
        jobs={jobs}
        loading={!project || !!loadingJobs}
        retry={failedJobs ? retryJobs : undefined}
      />
    </div>
  );
}
