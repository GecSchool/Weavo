import { needsAttention, statusLabel } from "../model/collectionStatus";

export function StatusText({ status }: { status: string }) {
  return (
    <span
      className={`inline-flex items-center gap-2 text-body-sm ${needsAttention(status) ? "text-destructive" : "text-muted-foreground"}`}
    >
      <span
        aria-hidden="true"
        className="size-1.5 shrink-0 rounded-full bg-current"
      />
      {statusLabel(status)}
    </span>
  );
}
