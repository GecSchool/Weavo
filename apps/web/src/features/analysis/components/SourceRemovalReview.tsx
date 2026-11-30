import type { ProjectSource } from "@/features/projects/types/projectApi";
import { Button } from "@/shared/components/ui/Button";
import { Dialog } from "@/shared/components/ui/Dialog";
import { muted } from "./reviewStyles";

export function SourceRemovalReview({
  open,
  close,
  onExitComplete,
  removal,
  revision,
  requestPending,
  requestError,
  disabled,
  removing,
  onRemove,
}: {
  open: boolean;
  close: () => void;
  onExitComplete: () => void;
  removal?: ProjectSource;
  revision: number;
  requestPending: boolean;
  requestError?: string;
  disabled: boolean;
  removing: boolean;
  onRemove: () => void;
}) {
  return (
    <Dialog
      kind="alertdialog"
      placement="drawer"
      open={open}
      onExitComplete={onExitComplete}
      onOpenChange={(open) => {
        if (!open && !requestPending) close();
      }}
      title="Add source removal to the draft?"
      description={removal?.listUrl}
      actions={
        <>
          <Button variant="outline" disabled={requestPending} onClick={close}>
            Cancel
          </Button>
          <Button disabled={disabled || !open} onClick={() => onRemove()}>
            {removing ? "Removing…" : "Remove in draft"}
          </Button>
        </>
      }
    >
      {removal && requestError && (
        <p className="m-0 text-body-sm text-destructive" role="alert">
          {requestError}
        </p>
      )}
      <p className={muted}>Draft revision {revision}.</p>
      <p className={muted}>
        Review the impact before final approval. The source stays connected
        until the draft is applied.
      </p>
    </Dialog>
  );
}
