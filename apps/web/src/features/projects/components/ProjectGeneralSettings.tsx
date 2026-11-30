"use client";

import { muted, sectionTitle } from "@/shared/components/workspaceStyles";
import { Button } from "@/shared/components/ui/Button";
import { FormField } from "@/shared/components/ui/FormField";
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
    fieldError,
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
        <FormField
          id="project-settings-name"
          label="Project name"
          feedback={{
            reserveSpace: false,
            message: fieldError
              ? { kind: "field-error", text: fieldError }
              : undefined,
          }}
        >
          {(field) => (
            <Input
              {...field}
              value={currentName}
              onChange={(event) => changeName(event.target.value)}
              required
              disabled={busy}
            />
          )}
        </FormField>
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
