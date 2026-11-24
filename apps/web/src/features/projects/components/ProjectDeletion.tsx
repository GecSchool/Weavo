"use client";

import { useState } from "react";
import { muted, sectionTitle } from "@/shared/components/workspaceStyles";
import { Button } from "@/shared/components/ui/Button";
import { AlertDialog } from "@/shared/components/ui/Dialog";
import { useProjectSettingsContext } from "../model/projectSettingsContext";

export function ProjectDeletion() {
  const [confirm, setConfirm] = useState(false);
  const {
    busy,
    remove,
    deletionBusy,
    checkRequired,
    checking,
    requestDeletion,
    confirmDeletion,
  } = useProjectSettingsContext();
  return (
    <>
      {" "}
      <section
        className="grid justify-items-start gap-2"
        aria-label="Danger zone"
      >
        <h2 className={sectionTitle}>Danger zone</h2>
        <p className={muted}>
          Deleting a project removes its data, API keys and source connections.
        </p>
        <p className={muted}>
          Other projects using shared sources are unaffected.
        </p>
        <Button
          variant="destructive"
          disabled={busy}
          onClick={() => {
            requestDeletion();
            setConfirm(true);
          }}
        >
          Delete project
        </Button>
      </section>
      <AlertDialog
        open={confirm}
        appearance="flat"
        onOpenChange={(open) => {
          if (!deletionBusy) setConfirm(open);
        }}
        title="Delete this project?"
        description="Project data, API keys and source connections will be removed. Other projects using shared sources are unaffected."
        actions={
          <>
            <Button
              variant="outline"
              disabled={deletionBusy}
              onClick={() => setConfirm(false)}
            >
              Cancel
            </Button>
            <Button
              variant={checkRequired || checking ? "outline" : "destructive"}
              disabled={deletionBusy}
              onClick={confirmDeletion}
            >
              {checking
                ? "Checking…"
                : checkRequired
                  ? "Check project status"
                  : remove.isPending
                    ? "Requesting…"
                    : "Delete project"}
            </Button>
          </>
        }
      >
        <p className={muted}>
          Cleanup may continue in the background after the request is accepted.
        </p>
        {checkRequired && (
          <p role="alert" className="m-0 text-body-sm text-destructive">
            The deletion request could not be confirmed. Check the project
            status before submitting another request.
          </p>
        )}
        {remove.data?.kind === "checked" && remove.data.available && (
          <p role="status" className={muted}>
            The project is still listed as available. You can submit another
            deletion request.
          </p>
        )}
        {remove.isError && (
          <p role="alert" className="m-0 text-body-sm text-destructive">
            We couldn’t request project deletion. Check the project and try
            again.
          </p>
        )}
      </AlertDialog>
    </>
  );
}
