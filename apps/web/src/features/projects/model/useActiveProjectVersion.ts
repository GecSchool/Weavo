import { useQuery } from "@tanstack/react-query";
import {
  activeSchemaOptions,
  pollProjectWhileAvailable,
} from "./projectQueries";
import { useProjectService } from "./projectServices";

export function useActiveProjectVersion(
  projectId: string,
  enabled: boolean,
  poll = false,
) {
  const services = useProjectService();
  return useQuery({
    ...activeSchemaOptions(services, projectId),
    select: (schema) => schema?.schemaVersion ?? null,
    enabled,
    refetchInterval: poll ? pollProjectWhileAvailable : undefined,
  });
}
