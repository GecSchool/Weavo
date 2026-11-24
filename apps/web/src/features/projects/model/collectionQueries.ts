import { queryOptions, skipToken } from "@tanstack/react-query";
import { projectScopeKey } from "./projectQueries";
import type { CollectionService } from "../types/collection";
import { jobFinished } from "./collectionStatus";

export const collectionKeys = {
  activeVersion: (projectId: string) =>
    [...projectScopeKey(projectId), "active-version"] as const,
  jobs: (projectId: string) => [...projectScopeKey(projectId), "jobs"] as const,
  jobDetail: (projectId: string, jobId?: string) =>
    [...projectScopeKey(projectId), "job-detail", jobId] as const,
};

export function activeVersionOptions(
  service: CollectionService,
  projectId: string,
) {
  return queryOptions({
    queryKey: collectionKeys.activeVersion(projectId),
    queryFn: ({ signal }) => service.activeVersion(projectId, signal),
  });
}

export function collectionJobsOptions(
  service: CollectionService,
  projectId: string,
  sourceId?: string,
) {
  return queryOptions({
    queryKey: [...collectionKeys.jobs(projectId), sourceId ?? null] as const,
    queryFn: ({ signal }) => service.listJobs(projectId, sourceId, signal),
    refetchInterval: ({ state }) => (state.status === "error" ? false : 8_000),
  });
}

export function collectionJobOptions(
  service: CollectionService,
  projectId: string,
  jobId?: string,
) {
  return queryOptions({
    queryKey: collectionKeys.jobDetail(projectId, jobId),
    queryFn: jobId
      ? ({ signal }) => service.getJob(projectId, jobId, signal)
      : skipToken,
    refetchInterval: ({ state: { data, status } }) =>
      status === "error" || (data && jobFinished(data)) ? false : 1_500,
  });
}
