import {
  pollProjectAfterSuccess,
  pollProjectWhileAvailable,
} from "./projectQueries";
import { useProjectService } from "./projectServices";
import { ApiError } from "@/shared/types/ApiError";
import { useQuery, type Query } from "@tanstack/react-query";
import { projectDetailsOptions, type projectDetailKey } from "./projectQueries";
import type { ProjectDetails } from "../types/projectApi";

export function useProjectDetails(
  projectId: string,
  refetchInterval?: (
    query: Query<
      ProjectDetails,
      Error,
      ProjectDetails,
      ReturnType<typeof projectDetailKey>
    >,
  ) => number | false,
) {
  const service = useProjectService();
  return useQuery({
    ...projectDetailsOptions(service, projectId),
    refetchInterval,
  });
}

export function projectWorkspaceName(project: {
  error: Error | null;
  data?: ProjectDetails;
}) {
  const error = project.error;
  const inaccessible =
    error instanceof ApiError &&
    (error.status === 401 || error.status === 403 || error.status === 404);
  return inaccessible ? "Project" : (project.data?.name ?? "Project");
}

export function useWorkspaceProjectDetails(projectId: string, section: string) {
  const poll =
    section === "Dashboard"
      ? pollProjectWhileAvailable
      : section === "Data" || section === "API access"
        ? pollProjectAfterSuccess
        : undefined;
  return useProjectDetails(projectId, poll);
}
