import { Button } from "@/shared/components/ui/Button";
import { AlertDialog } from "@/shared/components/ui/Dialog";
import { CopyAction } from "./CopyAction";

export function NewKeyDialog({
  secret,
  close,
}: {
  secret: string;
  close: () => void;
}) {
  return (
    <AlertDialog
      open
      title="Copy your new API key"
      description="Your key is shown only once. Store it somewhere safe."
      appearance="flat"
      onOpenChange={(open) => {
        if (!open) close();
      }}
      actions={<Button onClick={close}>I&apos;ve saved my key</Button>}
    >
      <div className="mt-4 flex flex-wrap items-center justify-between gap-2 rounded-md bg-secondary px-3 py-2">
        <code className="min-w-0 font-code text-code-sm break-all">
          {secret}
        </code>
        <CopyAction value={secret} label="Copy new API key" />
      </div>
    </AlertDialog>
  );
}
