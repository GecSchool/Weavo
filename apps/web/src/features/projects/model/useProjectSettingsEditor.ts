import { useUnsavedChanges } from "@/shared/model/useUnsavedChanges";
import { useProjectSettings } from "./useProjectSettings";
import { useProjectPreferenceFields } from "./useProjectPreferenceFields";

export function useProjectSettingsEditor(projectId: string, sourceId?: string) {
  const settings = useProjectSettings(projectId);
  const project = settings.project.data;
  const save = settings.save;
  const remove = settings.remove;
  const { draft, checkingDraft, draftAction } = settings;
  const checkRequired = remove.data?.kind === "unconfirmed";
  const checking = remove.isPending && remove.variables === "check";
  const deletionAcceptedOrUnavailable =
    remove.data?.kind === "accepted" ||
    (remove.data?.kind === "checked" && !remove.data.available);
  const deletionBusy = remove.isPending || deletionAcceptedOrUnavailable;
  const busy = save.isPending || deletionBusy || draft.isPending;

  const { dirty, general, notifications } = useProjectPreferenceFields(
    project,
    save,
    busy,
  );
  const unsaved = useUnsavedChanges(dirty);
  const canManageSources = !busy && draft.data?.kind !== "ready";
  const openDraft = () => {
    if (canManageSources && unsaved.confirmNavigation()) {
      draft.mutate({ action: draftAction, sourceId });
    }
  };
  function requestDeletion() {
    if (!checkRequired) remove.reset();
  }
  return {
    project,
    projectFailed: settings.project.isError,
    retryProject: settings.retryProject,
    onNavigate: unsaved.onNavigate,
    sections: {
      general,
      notifications,
      sources: {
        sources: project?.sources ?? [],
        sourceId,
        draftKind: draft.data?.kind,
        draftFailed: draft.isError,
        draftPending: draft.isPending,
        draftAction,
        checkingDraft,
        canManageSources,
        openDraft,
      },
      deletion: {
        busy,
        deletionBusy,
        checkRequired,
        checking,
        pending: remove.isPending,
        stillAvailable:
          remove.data?.kind === "checked" && remove.data.available,
        failed: remove.isError,
        requestDeletion,
        confirmDeletion: () =>
          remove.mutate(checkRequired ? "check" : "delete"),
      },
    },
  };
}
