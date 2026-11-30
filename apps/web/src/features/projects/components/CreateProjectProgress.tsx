"use client";

import { useId } from "react";
import { useModalDialog } from "@/shared/model/useModalDialog";
import { OperationProgress } from "@/shared/components/ui/OperationProgress";
import { Button } from "@/shared/components/ui/Button";
import type { ProjectCreationProgress } from "../model/projectCreationProgressContext";

export function CreateProjectProgress({
  progress,
  open,
  onClose,
}: {
  progress: ProjectCreationProgress;
  open: boolean;
  onClose: () => void;
}) {
  const titleId = useId();
  const dialog = useModalDialog(open);
  const { name, sourceCount, phase, leave, retryStatus } = progress;
  const copy = {
    creating: ["Creating project…", "Saving your project and sources."],
    starting: ["Starting analysis…", "Sending your sources for analysis."],
    running: [
      "Analysis in progress",
      "Checking your sources and suggesting common fields.",
    ],
    "status-error": [
      "Analysis status unavailable",
      "The request was accepted. Check its status again or return to the dashboard.",
    ],
  } as const;

  return (
    <dialog
      ref={dialog}
      aria-labelledby={titleId}
      className="ui-dialog project-creation-dialog fixed inset-0 m-auto w-full [max-width:min(var(--size-dialog-max-width),_calc(100%_-_var(--size-dialog-viewport-inset)))] [max-height:calc(100%_-_var(--size-dialog-viewport-inset))] rounded-lg border-0 bg-transparent p-0 font-ui shadow-ui-dialog backdrop:bg-dialog-scrim"
      onCancel={(event) => {
        event.preventDefault();
        leave?.();
      }}
      onClose={(event) => {
        if (!event.currentTarget.open) onClose();
      }}
    >
      <OperationProgress
        title={copy[phase][0]}
        headingId={titleId}
        context={`${name} · ${sourceCount} ${sourceCount === 1 ? "source" : "sources"}`}
        description={copy[phase][1]}
        showIndicator={phase !== "status-error"}
        actions={
          leave && (
            <div className="flex flex-wrap gap-2">
              {retryStatus && (
                <Button size="sm" onClick={retryStatus}>
                  Check again
                </Button>
              )}
              <Button size="sm" variant="outline" onClick={leave}>
                Back to dashboard
              </Button>
            </div>
          )
        }
      />
    </dialog>
  );
}
