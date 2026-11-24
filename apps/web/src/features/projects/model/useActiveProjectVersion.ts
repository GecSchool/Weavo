import { useQuery } from "@tanstack/react-query";
import { activeSchemaOptions } from "./projectQueries";
import { useProjectService } from "./projectServices";

export function useActiveProjectVersion(
  projectId: string,
  enabled: boolean,
  poll = false,
) {
  const services = useProjectService();
  return useQuery({
    ...activeSchemaOptions(services, projectId),
    select: (schema) => schema?.schema_version ?? null,
    enabled,
    refetchInterval: ({ state }) =>
      poll && state.status !== "error" ? 8_000 : false,
  });
}
