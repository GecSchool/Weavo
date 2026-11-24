import { ApiError } from "@/shared/types/ApiError";
import { useQuery, type Query } from "@tanstack/react-query";
import { useWebRuntime } from "@/features/auth/model/AuthProvider";
import { createProjectService } from "../services/projectService";
import type { ProjectDetails } from "../types/projectApi";

export function useProjectDetails(
  projectId: string,
  refetchInterval?: (
    query: Query<
      ProjectDetails,
      Error,
      ProjectDetails,
      readonly ["projects", string, "detail"]
    >,
  ) => number | false,
) {
  const { clients } = useWebRuntime();
  const service = createProjectService(clients.control);
  return useQuery({
    queryKey: ["projects", projectId, "detail"] as const,
    queryFn: ({ signal }) => service.get(projectId, signal),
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
