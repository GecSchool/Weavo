import type { AppliedChange, ProjectJob } from "../types/collection";
import { collectionResultStatus } from "./collectionJobLifecycle";

const labels: Record<string, string> = {
  ACCEPTED: "Request received",
  QUEUED: "Preparing",
  PENDING: "Preparing",
  PREPARING: "Preparing",
  WAITING: "Waiting",
  RUNNING: "Running",
  COLLECTING: "Collecting",
  INGESTING: "Ingesting",
  APPLYING: "Applying",
  PROCESSING_SOURCE_RESULTS: "Collection finished · Processing source results",
  ANALYSIS_FINISHED: "Analysis finished",
  READY: "Ready",
  ACTIVE: "Active",
  SUCCEEDED: "Complete",
  COMPLETED: "Complete",
  FAILED: "Failed",
  PARTIAL: "Some sources need review",
  NO_CHANGE: "No new data",
  CANCELLED: "Canceled",
  NEEDS_REVIEW: "Needs review",
  CONFIRMATION_REQUIRED: "Needs review",
  APPROVAL_REQUIRED: "Awaiting approval",
  RECOVERING: "Recovering",
};

const attention = new Set([
  "FAILED",
  "PARTIAL",
  "NEEDS_REVIEW",
  "CONFIRMATION_REQUIRED",
  "APPROVAL_REQUIRED",
]);

export function statusLabel(status: string) {
  return labels[status] ?? status.replaceAll("_", " ").toLowerCase();
}

export function needsAttention(status: string) {
  return attention.has(status);
}

const changeKinds = {
  INITIAL: "Initial collection",
  SOURCE_CHANGE: "Source changes",
  SCHEMA_REVISION: "Schema revision",
  CONNECTOR_UPDATE: "Collection rule update",
  SCHEMA_METADATA: "Field display update",
};

const changeStates = {
  APPLYING: "Applying change",
  HELD: "Application on hold",
  COMPLETED: "Application complete",
  FAILED: "Application failed",
};

export function changeKindLabel(kind: AppliedChange["kind"]) {
  return changeKinds[kind];
}

export function changeStateLabel(state: AppliedChange["state"]) {
  return changeStates[state];
}

export function taskResultLabel(job: ProjectJob) {
  return job.changeResult
    ? changeStateLabel(job.changeResult.state)
    : statusLabel(collectionResultStatus(job));
}
