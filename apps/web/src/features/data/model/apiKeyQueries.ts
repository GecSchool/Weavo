import { queryOptions } from "@tanstack/react-query";
import { projectScopeKey } from "@/features/projects/model/projectQueries";
import type { ProjectKeyService } from "../types/apiKeys";

export function projectApiKeysKey(projectId: string) {
  return [...projectScopeKey(projectId), "api-keys"] as const;
}

export function apiKeyListOptions(
  service: ProjectKeyService,
  projectId: string,
) {
  return queryOptions({
    queryKey: projectApiKeysKey(projectId),
    queryFn: ({ signal }) => service.list(signal),
  });
}
