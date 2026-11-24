import { useQuery } from "@tanstack/react-query";
import { activeSchemaOptions } from "@/features/analysis/model/analysisQueries";
import { useAnalysisServices } from "@/features/analysis/model/analysisServices";

export function useActiveProjectVersion(
  projectId: string,
  enabled: boolean,
  poll = false,
) {
  const services = useAnalysisServices();
  return useQuery({
    ...activeSchemaOptions(services, projectId),
    select: (schema) => schema?.schema_version ?? null,
    enabled,
    refetchInterval: ({ state }) =>
      poll && state.status !== "error" ? 8_000 : false,
  });
}
