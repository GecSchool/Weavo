import { Button } from "@/shared/components/ui/Button";

const buttonSize =
  "min-h-[var(--size-control-default)] min-w-0 h-auto whitespace-normal px-2 py-1 text-center sm:px-4";

export function ApprovalActions({
  backLabel,
  onBack,
  onCancel,
  cancelDisabled,
  action,
  className,
}: {
  backLabel: string;
  onBack: () => void;
  onCancel: () => void;
  cancelDisabled: boolean;
  action?: { label: string; disabled?: boolean; onClick: () => void };
  className?: string;
}) {
  return (
    <footer className={`flex min-w-0 items-center gap-2 ${className ?? ""}`}>
      <Button className={buttonSize} variant="outline" onClick={onBack}>
        {backLabel}
      </Button>
      <Button
        className={buttonSize}
        variant="link"
        disabled={cancelDisabled}
        onClick={onCancel}
      >
        Cancel draft
      </Button>
      {action && (
        <Button
          className={`${buttonSize} ml-auto`}
          disabled={action.disabled}
          onClick={action.onClick}
        >
          {action.label}
        </Button>
      )}
    </footer>
  );
}
