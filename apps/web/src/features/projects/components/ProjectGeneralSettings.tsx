"use client";

import { muted, sectionTitle } from "@/shared/components/workspaceStyles";
import { Button } from "@/shared/components/ui/Button";
import { Label } from "@/shared/components/ui/Label";
import { Input } from "@/shared/components/ui/Input";
import { useProjectSettingsContext } from "../model/projectSettingsContext";

export function ProjectGeneralSettings() {
  const {
    purpose,
    currentName,
    busy,
    changeName,
    canSaveName,
    submitName,
    saving,
    saved,
    error,
  } = useProjectSettingsContext("general");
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
        <Label htmlFor="project-settings-name">Project name</Label>
        <Input
          id="project-settings-name"
          value={currentName}
          onChange={(event) => changeName(event.target.value)}
          required
          disabled={busy}
        />
        <Button type="submit" variant="outline" disabled={!canSaveName}>
          {saving ? "Saving…" : "Save name"}
        </Button>
        {error && (
          <p className="m-0 text-body-sm text-destructive" role="alert">
            {error}
          </p>
        )}
        {saved && (
          <p className={muted} role="status">
            Project name saved.
          </p>
        )}
      </form>
      <div className="grid gap-1">
        <p className="m-0 text-body-xs text-muted-foreground">
          Collection purpose is set at creation and cannot be changed.
        </p>
        <p className="m-0 break-words text-body-sm">{purpose}</p>
      </div>
    </section>
  );
}
