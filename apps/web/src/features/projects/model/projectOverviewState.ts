import { ApiError } from "@/shared/types/ApiError";
import { isHttpStatus } from "@/shared/model/apiFailure";
import { sourceAttention } from "./sourceCollectionState";
import type { ProjectJob } from "../types/collection";
import type { ProjectDetails } from "../types/projectApi";

export function projectOverviewState(
  project: ProjectDetails,
  jobs: ProjectJob[],
  failure: Error | null,
  startingAnalysis: boolean,
) {
  const noActiveSources =
    failure instanceof ApiError &&
    failure.status === 409 &&
    failure.code === "NO_ACTIVE_SOURCES";
  const attention = sourceAttention(project.sources, jobs);
  let failureMessage: string | undefined;
  if (failure) {
    if (noActiveSources) {
      failureMessage =
        "No active sources. Add a source in project settings before requesting collection.";
    } else if (isHttpStatus(failure, 401, 403)) {
      failureMessage = "You don’t have permission to request this job.";
    } else if (isHttpStatus(failure, 429)) {
      failureMessage = "Too many requests. Wait a moment and try again.";
    } else {
      failureMessage = startingAnalysis
        ? "We couldn’t start the analysis. Try again."
        : "We couldn’t request collection. Try again.";
    }
  }
  return { noActiveSources, attention, failureMessage };
}
