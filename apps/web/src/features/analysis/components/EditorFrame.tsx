import {
  useLayoutEffect,
  useRef,
  useState,
  type FormEvent,
  type ReactNode,
} from "react";
import { Button } from "@/shared/components/ui/Button";
import { AlertDialog, Dialog } from "@/shared/components/ui/Dialog";

export function EditorFrame({
  title,
  drawer,
  inline = false,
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
  inline?: boolean;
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
  const headingRef = useRef<HTMLHeadingElement>(null);
  useLayoutEffect(() => {
    if (!inline) return;
    const heading = headingRef.current;
    const workspace = heading?.closest("main");
    heading?.focus({ preventScroll: true });
    return () => {
      queueMicrotask(() => {
        if (
          document.activeElement === document.body &&
          workspace?.isConnected
        ) {
          workspace
            .querySelector<HTMLElement>('button[aria-current="step"]')
            ?.focus({ preventScroll: true });
        }
      });
    };
  }, [inline]);
  function closeEditor() {
    if (saving) return;
    if (dirty) setDiscard(true);
    else onClose();
  }
  const form = (
    <form
      className={drawer ? "mt-4 flex min-h-0 flex-col" : "mt-4 grid gap-4"}
      onSubmit={onSubmit}
      noValidate
    >
      <div
        className={
          drawer
            ? "grid min-h-0 gap-4 overflow-y-auto overflow-x-hidden pb-4 px-1 -mx-1"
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
        {(error || serverError) && (
          <p role="alert" className="m-0 text-body-sm text-destructive">
            {error || serverError}
          </p>
        )}
      </div>
      <div
        className={
          drawer
            ? "grid shrink-0 gap-2 border-0 border-t border-solid border-border pt-3"
            : "contents"
        }
      >
        <div
          className={
            drawer ? "flex flex-wrap gap-2" : "flex flex-wrap justify-end gap-2"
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
            {saving ? "Saving…" : saveLabel}
          </Button>
        </div>
        {drawer && (
          <p className="m-0 text-body-xs text-muted-foreground">
            Changes need validation before approval.
          </p>
        )}
      </div>
    </form>
  );
  return (
    <>
      {inline ? (
        <section
          className="w-full max-w-project-create"
          aria-label={title}
          onKeyDown={(event) => {
            if (event.key === "Escape" && !event.defaultPrevented) {
              event.preventDefault();
              closeEditor();
            }
          }}
        >
          <h2 ref={headingRef} tabIndex={-1} className="m-0 text-title-lg">
            {title}
          </h2>
          {form}
        </section>
      ) : (
        <Dialog
          open
          title={title}
          placement={drawer ? "drawer" : "centered"}
          onOpenChange={(open) => {
            if (!open) closeEditor();
          }}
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
