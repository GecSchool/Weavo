import { Button } from "@/shared/components/ui/Button";
import { AlertDialog } from "@/shared/components/ui/Dialog";

const errorClass = "m-0 text-body-sm text-destructive";
type DialogInputs = { busy: boolean; close: () => void };

export function RevokeKeyDialog({
  name,
  busy,
  checkRequired,
  checking,
  error,
  close,
  submit,
}: DialogInputs & {
  name: string;
  checkRequired: boolean;
  checking: boolean;
  error?: string;
  submit: () => void;
}) {
  return (
    <AlertDialog
      open
      title="Revoke this key?"
      description="Applications using this key will lose access once revocation completes."
      appearance="flat"
      onOpenChange={(open) => {
        if (!open && !busy) close();
      }}
      actions={
        <>
          <Button variant="outline" disabled={busy} onClick={close}>
            Cancel
          </Button>
          <Button
            variant={checkRequired || checking ? "outline" : "destructive"}
            disabled={busy}
            onClick={submit}
          >
            {checking
              ? "Checking…"
              : checkRequired
                ? "Check key status"
                : busy
                  ? "Revoking…"
                  : "Revoke key"}
          </Button>
        </>
      }
    >
      <p className="mt-4 mb-0 break-words text-body-sm font-medium">{name}</p>
      {error && (
        <p className={errorClass} role="alert">
          {error}
        </p>
      )}
    </AlertDialog>
  );
}
