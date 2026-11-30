import { useActiveProjectVersion } from "./useActiveProjectVersion";
import { useOpenProjectDraft } from "./useOpenProjectDraft";
import { useProjectPageContext } from "./projectPageContext";

export function useCollectionSettings(projectId: string) {
  const { project } = useProjectPageContext();
  const activeVersion = useActiveProjectVersion(projectId, project.isSuccess);
  const { draft, checkingDraft, draftAction } = useOpenProjectDraft(
    projectId,
    true,
  );
  const canOpenDraft =
    !draft.isPending &&
    draft.data?.kind !== "ready" &&
    (draftAction === "check" ||
      (!!project.data?.sources.length &&
        activeVersion.isSuccess &&
        !!activeVersion.data));

  return {
    project,
    activeVersion,
    draft,
    checkingDraft,
    draftAction,
    canOpenDraft,
    openDraft: () => {
      if (canOpenDraft) draft.mutate({ action: draftAction });
    },
    retryProject: () => void project.refetch(),
    retryActiveVersion: () => void activeVersion.refetch(),
  };
}
