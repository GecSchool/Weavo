import Link from "next/link";
import { LoadingTable } from "@/shared/components/LoadingTable";
import { RetryNotice } from "@/shared/components/RetryNotice";
import {
  divider,
  muted,
  dashboardSectionTitle,
} from "@/shared/components/workspaceStyles";
import { readableDate } from "@/shared/model/readableDate";
import { changeKindLabel, taskResultLabel } from "../model/collectionStatus";
import { dashboardHref } from "../model/projectLinks";
import type { ProjectJob } from "../types/collection";
import { compactTextLink, textLink } from "./collectionStyles";

export function RecentProjectTasks({
  projectId,
  currentJobId,
  jobs,
  failed,
  loading,
  retry,
}: {
  projectId: string;
  currentJobId: string | null;
  jobs: ProjectJob[];
  failed: boolean;
  loading: boolean;
  retry: () => void;
}) {
  return (
    <section className="grid gap-3" aria-label="Recent activity">
      <h2 className={dashboardSectionTitle}>Recent activity</h2>
      {currentJobId && (
        <Link
          className={textLink}
          href={dashboardHref(projectId, { jobId: currentJobId })}
        >
          View current task
        </Link>
      )}
      {failed ? (
        <RetryNotice text="We couldn’t load recent tasks." retry={retry} />
      ) : loading ? (
        <LoadingTable label="Loading tasks…" columns={2} />
      ) : jobs.length ? (
        <ul className="m-0 list-none p-0">
          {jobs.map((job) => (
            <li
              key={job.id}
              className={`${divider} grid gap-3 py-4 sm:grid-cols-[minmax(0,1fr)_auto] sm:items-center`}
            >
              <div className="grid gap-1">
                <p className="m-0 text-body-sm">
                  {job.changeResult
                    ? changeKindLabel(job.changeResult.kind)
                    : job.type.replaceAll("_", " ").toLowerCase()}{" "}
                  · {taskResultLabel(job)}
                </p>
                <p className={muted}>{readableDate(job.createdAt)}</p>
              </div>
              <Link
                className={compactTextLink}
                href={dashboardHref(projectId, { jobId: job.id })}
              >
                View task
              </Link>
            </li>
          ))}
        </ul>
      ) : (
        <p className={muted}>No tasks have been recorded.</p>
      )}
    </section>
  );
}
