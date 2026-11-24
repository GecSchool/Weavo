"use client";

import { muted, sectionTitle } from "@/shared/components/workspaceStyles";
import { Button } from "@/shared/components/ui/Button";
import { ProjectEmailPreference } from "./ProjectEmailPreference";
import { useProjectSettingsContext } from "../model/projectSettingsContext";

export function ProjectNotificationSettings() {
  const {
    emailsEnabled,
    busy,
    changeEmail,
    canSaveEmail,
    submitEmail,
    saving,
    error,
    saved,
  } = useProjectSettingsContext("notifications");
  return (
    <section
      className="grid justify-items-start gap-3"
      aria-label="Notifications"
    >
      <h2 className={sectionTitle}>Notifications</h2>
      <ProjectEmailPreference
        checked={emailsEnabled}
        disabled={busy}
        onChange={changeEmail}
      />
      <Button variant="outline" onClick={submitEmail} disabled={!canSaveEmail}>
        {saving ? "Saving…" : "Save notifications"}
      </Button>
      {error && (
        <p className="m-0 text-body-sm text-destructive" role="alert">
          {error}
        </p>
      )}
      {saved && (
        <p className={muted} role="status">
          Notification preference saved.
        </p>
      )}
    </section>
  );
}
