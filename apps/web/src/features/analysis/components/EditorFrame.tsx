import { useState, type FormEvent, type ReactNode } from "react";
import { FormFieldFeedback } from "@/shared/components/ui/FormFieldFeedback";
import { Button } from "@/shared/components/ui/Button";
import { AlertDialog, Dialog } from "@/shared/components/ui/Dialog";
import { Drawer } from "@/shared/components/ui/Drawer";

export function EditorFrame({
  title,
  drawer,
  fieldDrawer,
  saveLabel = "Save draft",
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
  fieldDrawer?: boolean;
  saveLabel?: string;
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
  const drawerLayout = drawer || fieldDrawer;
  function closeEditor() {
    if (saving) return;
    if (dirty) setDiscard(true);
    else onClose();
  }

  function onOpenChange(open: boolean) {
    if (!open) closeEditor();
  }

  const message = error || serverError;
  const draftActions = (
    <>
      <Button variant="outline" onClick={closeEditor} disabled={saving}>
        Cancel
      </Button>
      <Button
        type="submit"
        disabled={blocked || saving || current !== revision}
      >
        {saving ? "Saving…" : saveLabel}
      </Button>
    </>
  );
  const form = (
    <form
      className={
        drawerLayout
          ? `mt-4 flex min-h-0 flex-col ${fieldDrawer ? "flex-1" : ""}`
          : "mt-4 grid gap-4"
      }
      onSubmit={onSubmit}
      noValidate
    >
      <div
        className={
          drawerLayout
            ? `grid min-h-0 gap-4 overflow-y-auto overflow-x-hidden pb-4 px-1 -mx-1 ${fieldDrawer ? "flex-1 content-start" : ""}`
            : "contents"
        }
      >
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
        <FormFieldFeedback
          lines={2}
          message={message ? { kind: "form-error", text: message } : undefined}
        />
      </div>
      <div
        className={
          drawerLayout
            ? "grid shrink-0 gap-2 border-0 border-t border-solid border-border pt-3"
            : "contents"
        }
      >
        <div
          className={`flex flex-wrap gap-2 ${fieldDrawer ? "items-center justify-between" : drawerLayout ? "" : "justify-end"}`}
        >
          {extra}
          {fieldDrawer ? (
            <div className="ml-auto flex flex-wrap justify-end gap-2">
              {draftActions}
            </div>
          ) : (
            draftActions
          )}
        </div>
        {drawerLayout && (
          <p className="m-0 text-body-xs text-muted-foreground">
            Changes need validation before approval.
          </p>
        )}
      </div>
    </form>
  );
  return (
    <>
      {fieldDrawer ? (
        <Drawer
          open
          title={title}
          onOpenChange={onOpenChange}
          className="overflow-hidden"
        >
          {form}
        </Drawer>
      ) : (
        <Dialog
          open
          title={title}
          placement={drawer ? "drawer" : "centered"}
          onOpenChange={onOpenChange}
          className={drawer ? "overflow-hidden" : "overflow-y-auto"}
        >
          {form}
        </Dialog>
      )}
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
