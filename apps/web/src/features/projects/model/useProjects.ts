"use client";

import {
  clearResumedCreation,
  useStartInitialAnalysis,
} from "./useStartInitialAnalysis";
import { useProjectService } from "./projectServices";
import { analysisHref } from "./projectLinks";
import { projectListRow } from "./projectListState";
import { useQuery } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { ApiError } from "@/shared/types/ApiError";
import type { ProjectService } from "../types/projectApi";

import { projectListOptions } from "./projectQueries";

export { analysisHref } from "./projectLinks";

export function useInitialAnalysisStart(
  service: ProjectService,
  userId?: string,
) {
  const router = useRouter();
  const start = useStartInitialAnalysis(service, userId);
  return {
    start,
    clearResumedCreation: (projectId: string) =>
      clearResumedCreation(userId, projectId),
    startAndNavigate: (projectId: string) =>
      start.mutate(projectId, {
        onSuccess: (id) => router.push(analysisHref(projectId, id)),
      }),
  };
}

export function useProjects(userId?: string) {
  const service = useProjectService();
  const launch = useInitialAnalysisStart(service, userId);
  const projects = useQuery(projectListOptions(service));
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
    startAnalysis: launch.startAndNavigate,
    retryList: () => void projects.refetch({ cancelRefetch: false }),
    clearResumedCreation: launch.clearResumedCreation,
  };
}
