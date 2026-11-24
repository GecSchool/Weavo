"use client";

import { analysisHref } from "./projectLinks";
import { projectListRow } from "./projectListState";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { useWebRuntime } from "@/features/auth/model/AuthProvider";
import { ApiError } from "@/shared/types/ApiError";
import { createProjectService } from "../services/projectService";
import type { ProjectService } from "../types/projectApi";
import {
  creationStorage,
  readCreationAttempt,
  startInitialAnalysis,
  writeCreationAttempt,
} from "./projectCreation";

export const projectsKey = ["projects"] as const;

export { analysisHref } from "./projectLinks";

export function useInitialAnalysisStart(
  service: ProjectService,
  userId?: string,
) {
  const router = useRouter();
  const cache = useQueryClient();
  function clearResumedCreation(projectId: string) {
    if (!userId) return;
    const storage = creationStorage();
    if (readCreationAttempt(storage, userId)?.projectId === projectId) {
      writeCreationAttempt(storage, userId, null);
    }
  }
  const start = useMutation({
    mutationFn: (project: string) => startInitialAnalysis(service, project),
    onSuccess: (id, project) => {
      clearResumedCreation(project);
      void cache.invalidateQueries({ queryKey: projectsKey });
      router.push(analysisHref(project, id));
    },
  });
  return { start, clearResumedCreation };
}

export function useProjects(userId?: string) {
  const { clients } = useWebRuntime();
  const service = createProjectService(clients.control);
  const launch = useInitialAnalysisStart(service, userId);
  const projects = useQuery({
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
  const accessDenied =
    projects.error instanceof ApiError &&
    (projects.error.status === 401 || projects.error.status === 403);
  const visibleProjects = accessDenied ? undefined : projects.data;
  return {
    projects,
    rows: visibleProjects?.map(projectListRow) ?? [],
    empty: projects.isSuccess && visibleProjects?.length === 0,
    hasDeleting:
      visibleProjects?.some(({ status }) => status === "DELETING") ?? false,
    hasFailedDeletion:
      visibleProjects?.some(({ status }) => status === "DELETE_FAILED") ??
      false,
    startFailed: launch.start.isError,
    starting: launch.start.isPending,
    startAnalysis: (projectId: string) => launch.start.mutate(projectId),
    retryList: () => void projects.refetch({ cancelRefetch: false }),
    clearResumedCreation: launch.clearResumedCreation,
  };
}
