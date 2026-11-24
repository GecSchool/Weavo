import { useState } from "react";
import { useUnsavedChanges } from "@/shared/model/useUnsavedChanges";
import { useProjectSettings } from "./useProjectSettings";

type SettingsEdits = { name?: string; email?: boolean };

export function useProjectSettingsEditor(projectId: string, sourceId?: string) {
  const settings = useProjectSettings(projectId);
  const project = settings.project.data;
  const [edits, setEdits] = useState<SettingsEdits>({});
  const save = settings.save;
  const unsaved = useUnsavedChanges(
    !!project &&
      ((edits.name !== undefined &&
        (edits.name.trim() !== project.name ||
          (save.isPending && save.variables?.name !== undefined))) ||
        (edits.email !== undefined && edits.email !== project.emailEnabled)),
  );
  const currentName = edits.name ?? project?.name ?? "";
  const emailsEnabled = edits.email ?? project?.emailEnabled ?? false;
  const remove = settings.remove;
  const { draft, checkingDraft, draftAction } = settings;
  const checkRequired = remove.data?.kind === "unconfirmed";
  const checking = remove.isPending && remove.variables === "check";
  const deletionAcceptedOrUnavailable =
    remove.data?.kind === "accepted" ||
    (remove.data?.kind === "checked" && !remove.data.available);
  const deletionBusy = remove.isPending || deletionAcceptedOrUnavailable;
  const saveName = () =>
    save.mutate(
      { name: currentName.trim() },
      {
        onSuccess: () =>
          setEdits((current) => ({ ...current, name: undefined })),
      },
    );
  const saveEmail = () =>
    save.mutate(
      { emailEnabled: emailsEnabled },
      {
        onSuccess: () =>
          setEdits((current) => ({ ...current, email: undefined })),
      },
    );
  const busy = save.isPending || deletionBusy || draft.isPending;

  const canSaveName =
    !busy && !!currentName.trim() && currentName.trim() !== project?.name;
  const canSaveEmail = !busy && emailsEnabled !== project?.emailEnabled;
  const canManageSources = !busy && draft.data?.kind !== "ready";
  const openDraft = () => {
    if (canManageSources && unsaved.confirmNavigation()) {
      draft.mutate({ action: draftAction, sourceId });
    }
  };
  function requestDeletion() {
    if (!checkRequired) remove.reset();
  }
  const updatingName = save.variables?.name !== undefined;
  const updatingEmail = save.variables?.emailEnabled !== undefined;
  return {
    project,
    projectFailed: settings.project.isError,
    retryProject: settings.retryProject,
    onNavigate: unsaved.onNavigate,
    sections: {
      general: {
        purpose: project?.purpose,
        currentName,
        busy,
        canSaveName,
        changeName: (name: string) =>
          setEdits((current) => ({ ...current, name })),
        submitName: () => {
          if (canSaveName) saveName();
        },
        saving: updatingName && save.isPending,
        saved: updatingName && save.isSuccess,
        error: updatingName && save.isError ? save.error.message : undefined,
      },
      notifications: {
        emailsEnabled,
        busy,
        canSaveEmail,
        changeEmail: (email: boolean) =>
          setEdits((current) => ({ ...current, email })),
        submitEmail: () => {
          if (canSaveEmail) saveEmail();
        },
        saving: updatingEmail && save.isPending,
        saved: updatingEmail && save.isSuccess,
        error: updatingEmail && save.isError ? save.error.message : undefined,
      },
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
