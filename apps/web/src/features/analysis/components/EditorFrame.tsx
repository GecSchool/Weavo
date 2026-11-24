import { useState, type FormEvent, type ReactNode } from "react";
import { Button } from "@/shared/components/ui/Button";
import { AlertDialog, Dialog } from "@/shared/components/ui/Dialog";

export function EditorFrame({
  title,
  drawer,
  revision,
  current,
  blocked,
  saving,
  dirty,
  error,
  serverError,
  refreshNotice,
  validation,
  latest,
  content,
  extra,
  evidence,
  onClose,
  onRebase,
  onSubmit,
}: {
  title: string;
  drawer: boolean;
  revision: number;
  current: number;
  blocked: boolean;
  saving: boolean;
  dirty: boolean;
  error?: string;
  serverError?: string;
  refreshNotice?: ReactNode;
  validation?: ReactNode;
  latest?: ReactNode;
  content: ReactNode;
  extra?: ReactNode;
  evidence?: ReactNode;
  onClose: () => void;
  onRebase: () => void;
  onSubmit: (event: FormEvent<HTMLFormElement>) => void;
}) {
  const [discard, setDiscard] = useState(false);
  function closeEditor() {
    if (saving) return;
    if (dirty) setDiscard(true);
    else onClose();
  }
  return (
    <>
      <Dialog
        open
        title={title}
        placement={drawer ? "drawer" : "centered"}
        onOpenChange={(open) => {
          if (!open) closeEditor();
        }}
        className="overflow-y-auto"
      >
        <form className="mt-4 grid gap-4" onSubmit={onSubmit} noValidate>
          {refreshNotice}
          {validation}
          {revision !== current && (
            <div className="grid justify-items-start gap-2">
              <p role="alert" className="m-0 text-body-sm">
                The server draft is now revision {current}. Your edits are
                preserved.
              </p>
              {latest}
              <Button
                variant="outline"
                onClick={onRebase}
                disabled={blocked || saving}
              >
                Keep edits and use revision {current}
              </Button>
            </div>
          )}
          {content}
          {evidence}
          {(error || serverError) && (
            <p role="alert" className="m-0 text-body-sm text-destructive">
              {error || serverError}
            </p>
          )}
          <div
            className={
              drawer
                ? "flex flex-wrap gap-2"
                : "flex flex-wrap justify-end gap-2"
            }
          >
            {extra}
            <Button variant="outline" onClick={closeEditor} disabled={saving}>
              Cancel
            </Button>
            <Button
              type="submit"
              disabled={blocked || saving || current !== revision}
            >
              {saving ? "Saving…" : drawer ? "Save to draft" : "Save draft"}
            </Button>
          </div>
          {drawer && (
            <p className="m-0 text-body-xs text-muted-foreground">
              Changes need validation before approval.
            </p>
          )}
        </form>
      </Dialog>
      <AlertDialog
        open={discard}
        title="Discard unsaved edits?"
        description="Your edits in this window will be lost. The saved draft stays available."
        onOpenChange={setDiscard}
        actions={
          <>
            <Button variant="outline" onClick={() => setDiscard(false)}>
              Keep editing
            </Button>
            <Button variant="destructive" onClick={onClose}>
              Discard edits
            </Button>
          </>
        }
      />
    </>
  );
}
