import { Button } from "@/shared/components/ui/Button";
import { AlertDialog } from "@/shared/components/ui/Dialog";
import { CopyableCode } from "./CopyableCode";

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
      <div className="mt-4 min-w-0">
        <CopyableCode text={secret} label="new API key" />
      </div>
    </AlertDialog>
  );
}
