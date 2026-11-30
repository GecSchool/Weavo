import type { JobSource, ProjectJob } from "../types/collection";

const terminal = new Set([
  "SUCCEEDED",
  "COMPLETED",
  "FAILED",
  "PARTIAL",
  "NO_CHANGE",
  "CANCELLED",
  "NEEDS_REVIEW",
  "CONFIRMATION_REQUIRED",
  "APPROVAL_REQUIRED",
]);
export function jobFinished(job: ProjectJob) {
  return (
    job.changeResult?.state !== "APPLYING" &&
    terminal.has(job.status) &&
    job.sources.every(({ status }) => terminal.has(status))
  );
}

const completed = new Set(["SUCCEEDED", "COMPLETED", "NO_CHANGE"]);

export function collectionCompleted(status: string) {
  return completed.has(status);
}

export function sourceResultStatus(source: JobSource) {
  return source.issue && completed.has(source.status)
    ? "NEEDS_REVIEW"
    : source.status;
}

export function collectionResultStatus(job: ProjectJob) {
  if (!terminal.has(job.status)) return job.status;
  if (
    !jobFinished(job) &&
    (completed.has(job.status) || job.status === "PARTIAL")
  ) {
    return "PROCESSING_SOURCE_RESULTS";
  }
  if (!job.sources.length || !completed.has(job.status)) return job.status;

  const outcomes = job.sources.map(sourceResultStatus);
  if (outcomes.every((status) => status === "NO_CHANGE")) return "NO_CHANGE";
  if (outcomes.every((status) => completed.has(status))) {
    return job.status === "NO_CHANGE" ? "SUCCEEDED" : job.status;
  }
  return outcomes.some((status) => completed.has(status))
    ? "PARTIAL"
    : "NEEDS_REVIEW";
}

export function collectionTaskProgress(job: ProjectJob | undefined) {
  const finished = !!job && jobFinished(job);
  const waiting =
    job &&
    ["ACCEPTED", "PENDING", "PREPARING", "QUEUED", "WAITING"].includes(
      job.status,
    );
  return { finished, waiting };
}
