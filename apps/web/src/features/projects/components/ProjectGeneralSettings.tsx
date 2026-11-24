"use client";

import { muted, sectionTitle } from "@/shared/components/workspaceStyles";
import { Button } from "@/shared/components/ui/Button";
import { Input } from "@/shared/components/ui/Input";
import { useProjectSettingsContext } from "../model/projectSettingsContext";

export function ProjectGeneralSettings() {
  const {
    project,
    currentName,
    busy,
    changeName,
    canSaveName,
    submitName,
    save,
  } = useProjectSettingsContext();
  return (
    <section
      className="grid justify-items-start gap-3"
      aria-label="General settings"
    >
      <h2 className={sectionTitle}>General</h2>
      <form
        className="grid w-full max-w-project-create justify-items-start gap-2"
        onSubmit={(event) => {
          event.preventDefault();
          submitName();
        }}
      >
        <label
          htmlFor="project-settings-name"
          className="text-body-sm font-medium"
        >
          Project name
        </label>
        <Input
          id="project-settings-name"
          value={currentName}
          onChange={(event) => changeName(event.target.value)}
          required
          disabled={busy}
        />
        <Button type="submit" variant="outline" disabled={!canSaveName}>
          Save name
        </Button>
        {save.variables?.name !== undefined && save.isError && (
          <p className="m-0 text-body-sm text-destructive" role="alert">
            {save.error.message}
          </p>
        )}
        {save.variables?.name !== undefined && save.isSuccess && (
          <p className={muted} role="status">
            Project name saved.
          </p>
        )}
      </form>
      <div className="grid gap-1">
        <p className={muted}>
          Collection purpose is set at creation and cannot be changed.
        </p>
        <p className="m-0 break-words text-body-sm">{project.purpose}</p>
      </div>
    </section>
  );
}
