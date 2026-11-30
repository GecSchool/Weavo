import { isHttpStatus } from "@/shared/model/apiFailure";
import { chooseAvailableProject, readLastProject } from "./lastProject";
import { useProjectList } from "./useProjectList";

export function useAccountWorkspaceProject(
  userId: string | undefined,
  enabled: boolean,
) {
  const projects = useProjectList(!!userId && enabled);
  const last = userId ? readLastProject(userId) : null;
  return {
    pending: projects.isPending,
    project: isHttpStatus(projects.error, 401, 403)
      ? undefined
      : chooseAvailableProject(projects.data ?? [], last),
  };
}
