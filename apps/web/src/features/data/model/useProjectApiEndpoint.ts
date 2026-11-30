import { useDataServices } from "./dataServices";
import { useProjectDataset } from "./useProjectDataset";

export function useProjectApiEndpoint(projectId: string) {
  const result = useProjectDataset(projectId);
  const { project } = result;
  const { origin } = useDataServices();
  const base =
    origin ||
    (typeof window === "undefined" ? undefined : window.location.origin);
  const changing =
    !!project.data?.currentAnalysisId ||
    (!!project.data &&
      ["APPLYING", "APPLY_DEFERRED", "APPLICATION_BLOCKED"].includes(
        project.data.status,
      ));
  return {
    ...result,
    changing,
    base,
    retryProject: () => void project.refetch(),
  };
}
