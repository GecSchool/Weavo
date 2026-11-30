import { isHttpStatus } from "@/shared/model/apiFailure";
import { useState } from "react";
import type { ProjectDetails } from "../types/projectApi";
import type { useProjectSettings } from "./useProjectSettings";

type SettingsEdits = { name?: string; email?: boolean };

export function useProjectPreferenceFields(
  project: ProjectDetails | undefined,
  save: ReturnType<typeof useProjectSettings>["save"],
  busy: boolean,
) {
  const [edits, setEdits] = useState<SettingsEdits>({});
  const dirty = Boolean(
    !!project &&
    ((edits.name !== undefined &&
      (edits.name.trim() !== project.name ||
        (save.isPending && save.variables?.name !== undefined))) ||
      (edits.email !== undefined && edits.email !== project.emailEnabled)),
  );
  const currentName = edits.name ?? project?.name ?? "";
  const emailsEnabled = edits.email ?? project?.emailEnabled ?? false;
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
  const canSaveName =
    !busy && !!currentName.trim() && currentName.trim() !== project?.name;
  const canSaveEmail = !busy && emailsEnabled !== project?.emailEnabled;
  const updatingName = save.variables?.name !== undefined;
  const updatingEmail = save.variables?.emailEnabled !== undefined;
  const permissionDenied = isHttpStatus(save.error, 401, 403);
  const nameRejected = updatingName && save.isError;
  const invalidName = nameRejected && isHttpStatus(save.error, 400, 422);
  const nameError = permissionDenied
    ? "You don’t have permission to change this project’s name."
    : "We couldn’t save the project name. Try again.";
  const emailError = permissionDenied
    ? "You don’t have permission to change project notifications."
    : "We couldn’t save your notification preferences. Try again.";
  return {
    dirty,
    general: {
      purpose: project?.purpose,
      currentName,
      busy,
      canSaveName,
      changeName: (name: string) => {
        if (invalidName) save.reset();
        setEdits((current) => ({ ...current, name }));
      },
      submitName: () => {
        if (canSaveName) saveName();
      },
      saving: updatingName && save.isPending,
      saved: updatingName && save.isSuccess,
      fieldError: invalidName
        ? "Check the project name and try again."
        : undefined,
      error: nameRejected && !invalidName ? nameError : undefined,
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
      error: updatingEmail && save.isError ? emailError : undefined,
    },
  };
}
