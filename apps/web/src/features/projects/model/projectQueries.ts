import { queryOptions, skipToken } from "@tanstack/react-query";
import type { ProjectService } from "../types/projectApi";

export const projectsKey = ["projects"] as const;
export const projectScopeKey = (projectId: string) =>
  [...projectsKey, projectId] as const;
export const projectDetailKey = (projectId: string) =>
  [...projectScopeKey(projectId), "detail"] as const;

export function projectDetailsOptions(
  service: ProjectService,
  projectId: string,
) {
  return queryOptions({
    queryKey: projectDetailKey(projectId),
    queryFn: ({ signal }) => service.get(projectId, signal),
  });
}

export function projectListOptions(service: ProjectService) {
  return queryOptions({
    queryKey: projectsKey,
    queryFn: ({ signal }) => service.list(signal),
    refetchInterval: ({ state }) =>
      state.status !== "error" &&
      state.data?.some(
        (item) =>
          item.status === "DELETING" ||
          (item.kind === "available" &&
            (!!item.currentJobId ||
              (item.status === "ANALYZING" && !!item.currentAnalysisId))),
      )
        ? 5_000
        : false,
  });
}

export const projectRecordsKey = (projectId: string) =>
  [...projectScopeKey(projectId), "records"] as const;

export const activeSchemaKey = (projectId: string) =>
  [...projectScopeKey(projectId), "schema"] as const;

export const PROJECT_POLL_INTERVAL_MS = 8_000;

export function pollProjectWhileAvailable({
  state,
}: {
  state: { status: string };
}) {
  return state.status === "error" ? false : PROJECT_POLL_INTERVAL_MS;
}

export function pollProjectAfterSuccess({
  state,
}: {
  state: { status: string };
}) {
  return state.status === "success" ? PROJECT_POLL_INTERVAL_MS : false;
}

export function activeSchemaOptions(
  service: ProjectService,
  projectId: string,
) {
  return queryOptions({
    queryKey: activeSchemaKey(projectId),
    queryFn: ({ signal }) => service.activeSchema(projectId, signal),
  });
}

export function initialAnalysisStatusOptions(
  service: Pick<ProjectService, "getAnalysisStatus">,
  analysis?: { projectId: string; analysisId: string },
) {
  return queryOptions({
    queryKey: [
      ...projectScopeKey(analysis?.projectId ?? ""),
      "analysis-status",
      analysis?.analysisId,
    ],
    queryFn: analysis
      ? ({ signal }) =>
          service.getAnalysisStatus(
            analysis.projectId,
            analysis.analysisId,
            signal,
          )
      : skipToken,
    refetchInterval: ({ state }) =>
      state.data === "RUNNING" && state.status !== "error" ? 1_500 : false,
  });
}
