import Link from "next/link";
import { readableDate } from "@/shared/model/readableDate";
import {
  changeKindLabel,
  needsAttention,
  taskResultLabel,
} from "../model/collectionStatus";
import { collectionResultStatus } from "../model/collectionJobLifecycle";
import { dashboardHref } from "../model/projectLinks";
import type { ProjectJob } from "../types/collection";
import { compactTextLink } from "./collectionStyles";
import { RecentProjectTaskRowLayout } from "./RecentProjectTaskRowLayout";

function taskTitle(job: ProjectJob) {
  if (job.changeResult) return changeKindLabel(job.changeResult.kind);
  const type = job.type.replaceAll("_", " ").toLowerCase();
  return type.charAt(0).toUpperCase() + type.slice(1);
}

export function RecentProjectTaskRow({
  job,
  projectId,
}: {
  job: ProjectJob;
  projectId: string;
}) {
  return (
    <RecentProjectTaskRowLayout
      title={`${taskTitle(job)} · ${taskResultLabel(job)}`}
      detail={
        <>
          {needsAttention(collectionResultStatus(job)) &&
            "Review the results and next steps for each source. · "}
          <time dateTime={job.createdAt}>{readableDate(job.createdAt)}</time>
        </>
      }
      action={
        <Link
          className={`${compactTextLink} justify-self-start`}
          href={dashboardHref(projectId, { jobId: job.id })}
        >
          View task
        </Link>
      }
    />
  );
}
