import { useApiKeyForm } from "../model/useApiKeyForm";
import { muted } from "@/shared/components/workspaceStyles";
import { Button } from "@/shared/components/ui/Button";
import { AlertDialog } from "@/shared/components/ui/Dialog";
import { Input } from "@/shared/components/ui/Input";

const errorClass = "m-0 text-body-sm text-destructive";
type DialogInputs = { busy: boolean; close: () => void };

export function CreateKeyDialog({
  busy,
  failed,
  unconfirmed,
  close,
  create,
}: DialogInputs & {
  failed: boolean;
  unconfirmed: boolean;
  create: (name: string) => void;
}) {
  const { name, setName, canSubmit, submit } = useApiKeyForm({
    busy,
    unconfirmed,
    create,
  });
  return (
    <AlertDialog
      open
      title="Create API key"
      description="Project keys are read-only. Give this key a recognizable name."
      appearance="flat"
      onOpenChange={(open) => {
        if (!open && !busy) close();
      }}
      actions={
        <>
          <Button variant="outline" disabled={busy} onClick={close}>
            {unconfirmed ? "Review key list" : "Cancel"}
          </Button>
          <Button type="submit" form="create-project-key" disabled={!canSubmit}>
            {busy ? "Creating…" : "Create key"}
          </Button>
        </>
      }
    >
      <form
        id="create-project-key"
        className="mt-4 grid gap-2"
        onSubmit={submit}
      >
        <label htmlFor="api-key-name" className="text-body-sm font-medium">
          Key name
        </label>
        <Input
          id="api-key-name"
          placeholder="e.g. Reporting service"
          value={name}
          disabled={busy || unconfirmed}
          onChange={(event) => setName(event.target.value)}
          required
        />
        {!unconfirmed && (
          <p className={muted}>The secret will be shown only once.</p>
        )}
        {unconfirmed ? (
          <p role="alert" className={errorClass}>
            We couldn’t confirm creation. The secret is available only in the
            creation response. Review the key list before creating another key.
          </p>
        ) : failed ? (
          <p role="alert" className={errorClass}>
            The service rejected this key request. Check the key name and try
            again.
          </p>
        ) : null}
      </form>
    </AlertDialog>
  );
}
