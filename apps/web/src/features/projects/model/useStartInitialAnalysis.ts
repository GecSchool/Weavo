import { useMutation, useQueryClient } from "@tanstack/react-query";
import type { ProjectService } from "../types/projectApi";
import { projectScopeKey, projectsKey } from "./projectQueries";
import {
  creationStorage,
  readCreationAttempt,
  startInitialAnalysis,
  writeCreationAttempt,
} from "./projectCreation";

export function clearResumedCreation(
  userId: string | undefined,
  projectId: string,
) {
  if (!userId) return;
  const storage = creationStorage();
  if (readCreationAttempt(storage, userId)?.projectId === projectId) {
    writeCreationAttempt(storage, userId, null);
  }
}

export function useStartInitialAnalysis(
  service: ProjectService,
  userId?: string,
) {
  const cache = useQueryClient();
  return useMutation({
    mutationFn: (projectId: string) => startInitialAnalysis(service, projectId),
    onSuccess: (_id, projectId) => {
      clearResumedCreation(userId, projectId);
      void cache.invalidateQueries({ queryKey: projectsKey, exact: true });
      void cache.invalidateQueries({ queryKey: projectScopeKey(projectId) });
    },
  });
}
