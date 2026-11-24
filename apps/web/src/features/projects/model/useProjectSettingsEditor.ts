import { useState } from "react";
import { useUnsavedChanges } from "@/shared/model/useUnsavedChanges";
import { useProjectSettings } from "./useProjectSettings";

type SettingsEdits = { name?: string; email?: boolean };

export function useProjectSettingsEditor(projectId: string, sourceId?: string) {
  const settings = useProjectSettings(projectId);
  const project = settings.project.data;
  const [edits, setEdits] = useState<SettingsEdits>({});
  const unsaved = useUnsavedChanges(
    !!project &&
      ((edits.name !== undefined && edits.name.trim() !== project.name) ||
        (edits.email !== undefined && edits.email !== project.emailEnabled)),
  );
  const [confirm, setConfirm] = useState(false);
  const currentName = edits.name ?? project?.name ?? "";
  const emailsEnabled = edits.email ?? project?.emailEnabled ?? false;
  const save = settings.save;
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
    setConfirm(true);
  }
  return {
    project,
    sourceId,
    projectQuery: settings.project,
    retryProject: settings.retryProject,
    onNavigate: unsaved.onNavigate,
    currentName,
    emailsEnabled,
    busy,
    save,
    canSaveName,
    canSaveEmail,
    changeName: (name: string) => setEdits((current) => ({ ...current, name })),
    changeEmail: (email: boolean) =>
      setEdits((current) => ({ ...current, email })),
    submitName: () => {
      if (canSaveName) saveName();
    },
    submitEmail: () => {
      if (canSaveEmail) saveEmail();
    },
    draft,
    checkingDraft,
    draftAction,
    canManageSources,
    openDraft,
    confirm,
    deletionBusy,
    checkRequired,
    checking,
    remove,
    requestDeletion,
    dismissDeletion: () => setConfirm(false),
    changeConfirm: (open: boolean) => {
      if (!deletionBusy) setConfirm(open);
    },
    confirmDeletion: () => remove.mutate(checkRequired ? "check" : "delete"),
  };
}
