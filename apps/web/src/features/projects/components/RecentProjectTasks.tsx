import Link from "next/link";
import { RetryNotice } from "@/shared/components/RetryNotice";
import {
  muted,
  dashboardSectionTitle,
} from "@/shared/components/workspaceStyles";
import { dashboardHref } from "../model/projectLinks";
import type { ProjectJob } from "../types/collection";
import { RecentProjectTaskRow } from "./RecentProjectTaskRow";
import { RecentProjectTaskRowSkeleton } from "./skeletons/RecentProjectTaskRowSkeleton";

export function RecentProjectTasks({
  projectId,
  currentJobId,
  jobs,
  loading,
  retry,
}: {
  projectId?: string;
  currentJobId?: string | null;
  jobs: ProjectJob[];
  loading: boolean;
  retry?: () => void;
}) {
  const highlightedJobId = currentJobId ?? jobs[0]?.id;
  return (
    <section className="grid gap-3" aria-label="Recent activity">
      <div className="flex flex-wrap items-center justify-between gap-x-3 gap-y-1 lg:py-1">
        <h2 className={dashboardSectionTitle}>Recent activity</h2>
        {projectId && highlightedJobId && (
          <Link
            className="text-body-xs-relaxed text-muted-foreground no-underline hover:underline"
            href={dashboardHref(projectId, { jobId: highlightedJobId })}
          >
            {currentJobId ? "View current task" : "View task details"}
          </Link>
        )}
      </div>
      {retry ? (
        <RetryNotice text="We couldn’t load recent tasks." retry={retry} />
      ) : loading || (projectId && jobs.length) ? (
        <ul className="m-0 list-none p-0">
          {loading ? (
            <RecentProjectTaskRowSkeleton />
          ) : (
            projectId &&
            jobs.map((job) => (
              <RecentProjectTaskRow
                key={job.id}
                job={job}
                projectId={projectId}
              />
            ))
          )}
        </ul>
      ) : (
        <p className={muted}>No tasks have been recorded.</p>
      )}
      {projectId && loading && (
        <p className="sr-only" role="status">
          Loading tasks…
        </p>
      )}
    </section>
  );
}
