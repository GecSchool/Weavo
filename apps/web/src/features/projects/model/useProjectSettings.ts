"use client";

import { useProjectDetails } from "./useProjectDetails";
import { useOpenProjectDraft } from "./useOpenProjectDraft";
import { useRemoveProject } from "./useRemoveProject";
import { useUpdateProjectSettings } from "./useUpdateProjectSettings";

export function useProjectSettings(projectId: string) {
  const project = useProjectDetails(projectId);
  const save = useUpdateProjectSettings(projectId);
  const remove = useRemoveProject(projectId);
  const draft = useOpenProjectDraft(projectId, false);
  return {
    project,
    retryProject: () => void project.refetch(),
    save,
    remove,
    ...draft,
  };
}
