import { useQuery } from "@tanstack/react-query";
import {
  activeSchemaOptions,
  pollProjectAfterSuccess,
} from "@/features/projects/model/projectQueries";
import { useProjectService } from "@/features/projects/model/projectServices";
import { useProjectPageContext } from "@/features/projects/model/projectPageContext";
import { isTransientReadError } from "@/shared/model/apiFailure";

function canKeepDataset(error: unknown) {
  return error === null || isTransientReadError(error);
}

export function useProjectDataset(projectId: string) {
  const service = useProjectService();
  const { project } = useProjectPageContext();
  const schema = useQuery({
    ...activeSchemaOptions(service, projectId),
    enabled: project.isSuccess,
    refetchInterval: pollProjectAfterSuccess,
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
