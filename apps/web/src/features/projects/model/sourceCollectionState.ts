import type { CollectionIssue, ProjectJob } from "../types/collection";
import type { ProjectSource } from "../types/projectApi";
import {
  collectionCompleted,
  collectionResultStatus,
  jobFinished,
  sourceResultStatus,
} from "./collectionJobLifecycle";
import { needsAttention } from "./collectionStatus";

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

export function sourceCollections(jobs: ProjectJob[], sourceId: string) {
  const history = jobs.flatMap((job) => {
    const result = job.sources.find(({ id }) => id === sourceId);
    return result ? [{ job, result }] : [];
  });
  const lastDecision = history.find(
    ({ job, result }) =>
      result.issue || (jobFinished(job) && collectionCompleted(result.status)),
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
  return collectionCompleted(status) ? "ANALYSIS_FINISHED" : status;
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
