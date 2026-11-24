import { useDataServices } from "./dataServices";
import { useProjectDataset } from "./useProjectRecords";

export function useProjectApiEndpoint(projectId: string) {
  const result = useProjectDataset(projectId);
  const { project } = result;
  const { origin: base } = useDataServices();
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
