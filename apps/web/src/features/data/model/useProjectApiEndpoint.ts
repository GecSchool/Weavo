import { useWebRuntime } from "@/features/auth/model/AuthProvider";
import { useProjectDataset } from "./useProjectRecords";

export function useProjectApiEndpoint(projectId: string) {
  const result = useProjectDataset(projectId);
  const { project } = result;
  const { clients } = useWebRuntime();
  const changing =
    !!project.data?.currentAnalysisId ||
    (!!project.data &&
      ["APPLYING", "APPLY_DEFERRED", "APPLICATION_BLOCKED"].includes(
        project.data.status,
      ));
  return {
    ...result,
    changing,
    base: clients.data.defaults.baseURL,
    retryProject: () => void project.refetch(),
  };
}
