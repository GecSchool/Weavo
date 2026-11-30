import { useEffect, useRef } from "react";
import { useQueryClient } from "@tanstack/react-query";
import type { ProjectDetails } from "@/features/projects/types/projectApi";
import { datasetKey } from "./recordQueries";

export function useProjectRecordPublication(
  projectId: string,
  version: number,
  project: ProjectDetails | undefined,
  listDenied: boolean,
  obsolete: boolean,
  refreshSchema: () => void,
) {
  const cache = useQueryClient();
  const currentJobId = project?.currentJobId ?? null;
  const sourceUpdates = JSON.stringify(
    project?.sources
      .map(({ id, lastSuccessAt }) => [id, lastSuccessAt] as const)
      .sort(([left], [right]) => left.localeCompare(right)) ?? [],
  );
  const refreshed = useRef(false);
  const previousPublication = useRef({
    currentJobId,
    sourceUpdates,
  });
  useEffect(() => {
    if (listDenied) {
      cache.removeQueries({
        queryKey: datasetKey(projectId, version),
        type: "inactive",
      });
    }
  }, [cache, listDenied, projectId, version]);
  useEffect(() => {
    if (!obsolete) {
      refreshed.current = false;
    } else if (!refreshed.current) {
      refreshed.current = true;
      refreshSchema();
    }
  }, [obsolete, refreshSchema]);
  useEffect(() => {
    const previous = previousPublication.current;
    previousPublication.current = { currentJobId, sourceUpdates };
    if (
      (previous.currentJobId && previous.currentJobId !== currentJobId) ||
      previous.sourceUpdates !== sourceUpdates
    ) {
      void cache.invalidateQueries({
        queryKey: datasetKey(projectId, version),
      });
    }
  }, [cache, currentJobId, sourceUpdates, projectId, version]);
}
