import { useProjectList } from "./useProjectList";
import { ApiError } from "@/shared/types/ApiError";

export function useProjectSwitcher() {
  const projects = useProjectList();
  const denied =
    projects.error instanceof ApiError &&
    (projects.error.status === 401 || projects.error.status === 403);
  const items = denied ? undefined : projects.data;

  return {
    items,
    pending: projects.isPending,
    failed: projects.isError,
    retrying: projects.isFetching,
    retry: () => void projects.refetch(),
  };
}
