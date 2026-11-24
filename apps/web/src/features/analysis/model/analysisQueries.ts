import { queryOptions } from "@tanstack/react-query";
import { projectScopeKey } from "@/features/projects/model/projectQueries";
import type { AnalysisDraftService, AnalysisServices } from "../types/analysis";

export const analysisKeys = {
  draft: (projectId: string, analysisId: string) =>
    [...projectScopeKey(projectId), "analysis", analysisId] as const,
  activeSchema: (projectId: string) =>
    [...projectScopeKey(projectId), "schema"] as const,
  samples: (projectId: string) =>
    [...projectScopeKey(projectId), "published-samples"] as const,
  job: (projectId: string, jobId: string) =>
    [...projectScopeKey(projectId), "job", jobId] as const,
};

export function analysisDraftOptions(
  service: AnalysisDraftService,
  projectId: string,
  analysisId: string,
) {
  return queryOptions({
    queryKey: analysisKeys.draft(projectId, analysisId),
    queryFn: ({ signal }) => service.get(signal),
  });
}

export function activeSchemaOptions(
  service: AnalysisServices,
  projectId: string,
) {
  return queryOptions({
    queryKey: analysisKeys.activeSchema(projectId),
    queryFn: ({ signal }) => service.activeSchema(projectId, signal),
  });
}

export function publishedSamplesOptions(
  service: AnalysisServices,
  projectId: string,
  version: number | undefined,
  open: boolean,
) {
  return queryOptions({
    queryKey: [...analysisKeys.samples(projectId), version],
    enabled: open && version !== undefined,
    queryFn: ({ signal }) =>
      version === undefined
        ? Promise.resolve([])
        : service.publishedSamples(projectId, version, signal),
  });
}

export function analysisJobOptions(
  service: AnalysisDraftService,
  projectId: string,
  jobId: string,
) {
  return queryOptions({
    queryKey: analysisKeys.job(projectId, jobId),
    queryFn: ({ signal }) => service.jobStatus(jobId, signal),
  });
}
