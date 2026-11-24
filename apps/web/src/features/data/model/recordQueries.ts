import { queryOptions, skipToken } from "@tanstack/react-query";
import { projectRecordsKey } from "@/features/projects/model/projectQueries";
import type { RecordService, RecordsCriteria } from "../types/records";

export function datasetKey(projectId: string, version: number) {
  return [...projectRecordsKey(projectId), version] as const;
}

export function recordListOptions(
  service: RecordService,
  key: ReturnType<typeof datasetKey>,
  criteria: RecordsCriteria,
  restartAt?: number,
) {
  return queryOptions({
    queryKey:
      restartAt === undefined
        ? ([...key, criteria] as const)
        : ([...key, criteria, restartAt] as const),
    queryFn: ({ signal }) => service.list(criteria, signal),
  });
}

export function recordDetailOptions(
  service: RecordService,
  key: ReturnType<typeof datasetKey>,
  id?: number,
  revision?: number,
) {
  return queryOptions({
    queryKey: [...key, "detail", id, revision] as const,
    queryFn:
      id === undefined ? skipToken : ({ signal }) => service.get(id, signal),
  });
}
