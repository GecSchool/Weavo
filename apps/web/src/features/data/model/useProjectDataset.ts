import { useQuery } from "@tanstack/react-query";
import { activeSchemaOptions } from "@/features/analysis/model/analysisQueries";
import { useAnalysisServices } from "@/features/analysis/model/analysisServices";
import { useProjectPageContext } from "@/features/projects/model/projectPageContext";
import { isTransientReadError } from "@/shared/model/apiFailure";

const refreshInterval = 8_000;

function canKeepDataset(error: unknown) {
  return error === null || isTransientReadError(error);
}

export function useProjectDataset(projectId: string) {
  const analysis = useAnalysisServices();
  const { project } = useProjectPageContext();
  const schema = useQuery({
    ...activeSchemaOptions(analysis, projectId),
    enabled: project.isSuccess,
    refetchInterval: ({ state }) =>
      state.status === "success" ? refreshInterval : false,
  });
  const metadataFailed = project.isError || schema.isError;
  const canShowConfirmedView =
    metadataFailed &&
    !!project.data &&
    !!schema.data &&
    canKeepDataset(project.error) &&
    canKeepDataset(schema.error);
  return {
    project,
    schema,
    metadataFailed,
    canShowConfirmedView,
    retryMetadata: () =>
      void (project.isError ? project.refetch() : schema.refetch()),
    refreshSchema: () => void schema.refetch(),
  };
}
