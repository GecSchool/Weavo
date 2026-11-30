import { dashboardSectionTitle } from "@/shared/components/workspaceStyles";
import { Metrics } from "./Metrics";
import { ProjectDashboardHeading } from "./ProjectDashboardHeading";
import { DashboardTextSkeleton } from "./skeletons/DashboardTextSkeleton";
import { ProjectSourceRowSkeleton } from "./skeletons/ProjectSourceRowSkeleton";
import { RecentProjectTaskRowSkeleton } from "./skeletons/RecentProjectTaskRowSkeleton";
import { dashboardOverviewLayout } from "./collectionStyles";

export function ProjectDashboardOverviewPending({ label }: { label: string }) {
  return (
    <div className={dashboardOverviewLayout}>
      <p className="sr-only" role="status">
        {label}
      </p>
      <div className="grid content-start gap-2 lg:min-h-dashboard-heading">
        <ProjectDashboardHeading />
      </div>
      <section className="grid gap-3" aria-label="Project overview">
        <h2 className={`${dashboardSectionTitle} lg:py-1`}>Project overview</h2>
        <Metrics
          prominent
          values={[
            [
              "Last successful update",
              <DashboardTextSkeleton key="last-success" size="wide" />,
            ],
            [
              "Active API version",
              <DashboardTextSkeleton key="version" size="compact" />,
            ],
            [
              "Recent activity",
              <DashboardTextSkeleton key="recent-activity" size="medium" />,
            ],
          ]}
        />
      </section>
      <section className="grid gap-3" aria-label="Sources">
        <div className="flex items-center justify-between gap-3 lg:py-1">
          <h2 className={dashboardSectionTitle}>Sources</h2>
          <span className="m-0 text-body-xs-relaxed text-muted-foreground">
            Collection status by source
          </span>
        </div>
        <ul className="m-0 grid list-none gap-3 p-0">
          <ProjectSourceRowSkeleton />
          <ProjectSourceRowSkeleton />
        </ul>
        <p className="m-0 text-body-xs-relaxed text-muted-foreground">
          Scheduled collection runs per source. Manual requests do not change
          the schedule.
        </p>
      </section>
      <section className="grid gap-3" aria-label="Recent activity">
        <div className="flex flex-wrap items-center justify-between gap-x-3 gap-y-1 lg:py-1">
          <h2 className={dashboardSectionTitle}>Recent activity</h2>
        </div>
        <ul className="m-0 list-none p-0">
          <RecentProjectTaskRowSkeleton />
        </ul>
      </section>
    </div>
  );
}
