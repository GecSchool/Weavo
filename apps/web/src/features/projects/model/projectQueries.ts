import { queryOptions } from "@tanstack/react-query";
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
