import type {
  AppliedChange,
  CollectionIssue,
  JobSource,
  ProjectJob,
} from "../types/collection";
import type { ProjectSource } from "../types/projectApi";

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

export function sourceAttention(sources: ProjectSource[], jobs: ProjectJob[]) {
  return sources.flatMap((source) => {
    const results = jobs.flatMap((job) =>
      job.sources.filter(({ id }) => id === source.id),
    );
    const latest = results[0];
    const recovering = source.status === "RECOVERING";
    const needsReview = needsAttention(source.status);
    const previousIssue =
      source.currentIssue === undefined &&
      !latest?.issue &&
      (recovering ||
        source.status === "NEEDS_REVIEW" ||
        source.status === "CONFIRMATION_REQUIRED")
        ? results.find(({ issue }) => issue)
        : undefined;
    const issue =
      source.currentIssue === undefined
        ? (latest?.issue ?? previousIssue?.issue)
        : (source.currentIssue ?? undefined);
    if (!recovering && !needsReview && !issue) return [];
    return [
      {
        source,
        status: recovering || needsReview ? source.status : "NEEDS_REVIEW",
        issue,
        previousIssue: !!previousIssue,
      },
    ];
  });
}

export function jobFinished(job: ProjectJob) {
  return (
    job.changeResult?.state !== "APPLYING" &&
    terminal.has(job.status) &&
    job.sources.every(({ status }) => terminal.has(status))
  );
}

const completed = new Set(["SUCCEEDED", "COMPLETED", "NO_CHANGE"]);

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

export function sourceCollections(jobs: ProjectJob[], sourceId: string) {
  const history = jobs.flatMap((job) => {
    const result = job.sources.find(({ id }) => id === sourceId);
    return result ? [{ job, result }] : [];
  });
  const lastDecision = history.find(
    ({ job, result }) =>
      result.issue || (jobFinished(job) && completed.has(result.status)),
  );
  return {
    history,
    latest: history[0],
    problem: lastDecision?.result.issue ? lastDecision : undefined,
  };
}

export function recheckStatus(job: ProjectJob | undefined) {
  if (!job) return "ACCEPTED";
  const status = collectionResultStatus(job);
  return completed.has(status) ? "ANALYSIS_FINISHED" : status;
}

export function issueTitle(issue: CollectionIssue | undefined) {
  switch (issue?.code) {
    case "EMPTY_LIST":
      return "No list items found";
    case "EMPTY_EXTRACTION":
      return "No successful extractions";
    default:
      return issue ? "Collection issue" : "Source details";
  }
}

export function issueExplanation(issue: CollectionIssue | undefined) {
  switch (issue?.code) {
    case "EMPTY_LIST":
      return "The collection found no list items. The source website may still contain items.";
    case "EMPTY_EXTRACTION":
      return "The collection found list items and produced zero successful extractions for this project.";
    case "ACCESS_BLOCKED":
      return "The source blocked access.";
    case "NAVIGATION_FAILED":
      return "The list could not be opened using the collection rules.";
    case "PARSER_FAILED":
    case "EXTRACTION_FAILED":
      return "The collection could not extract records using the current rules.";
    case "INGESTION_FAILED":
      return "Ingestion failed";
    case "TECHNICAL_FAILURE":
      return "A service error interrupted the collection.";
    default:
      return issue ? "Review this source in collection settings." : undefined;
  }
}

function isEmptyResult(issue: CollectionIssue | undefined) {
  return issue?.code === "EMPTY_LIST" || issue?.code === "EMPTY_EXTRACTION";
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

export function sourceCollectionDetailState(
  jobs: ProjectJob[],
  source: ProjectSource,
  recheckJob: ProjectJob | undefined,
  recheckPending: boolean,
  failed: boolean,
  checkingAccount: boolean,
) {
  const { latest, history, problem } = sourceCollections(jobs, source.id);
  const issue =
    source.currentIssue === undefined
      ? (problem?.result.issue ?? undefined)
      : (source.currentIssue ?? undefined);
  const issueInHistory =
    source.currentIssue === undefined ? problem : undefined;
  const reportedResult = issueInHistory?.result ?? latest?.result;
  const overviewStatus = recheckPending
    ? recheckStatus(recheckJob)
    : source.currentIssue === undefined &&
        source.status !== "RECOVERING" &&
        reportedResult
      ? sourceResultStatus(reportedResult)
      : source.status;
  const requiresRecheck = isEmptyResult(issue);
  const canRequest =
    source.currentIssue === undefined
      ? requiresRecheck
      : source.currentIssue?.recheckAllowed === true;
  const mayRequest =
    canRequest &&
    (!failed || source.currentIssue !== undefined) &&
    !recheckPending &&
    !checkingAccount;
  return {
    latest,
    history,
    problem: issueInHistory,
    issue,
    overviewStatus,
    requiresRecheck,
    canRequest,
    mayRequest,
  };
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
