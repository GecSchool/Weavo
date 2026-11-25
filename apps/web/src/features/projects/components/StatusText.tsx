import { needsAttention, statusLabel } from "../model/collectionStatus";

export function StatusText({
  status,
  size = "xs",
}: {
  status: string;
  size?: "xs" | "sm";
}) {
  return (
    <span
      className={`inline-flex items-center gap-2 ${size === "xs" ? "text-body-xs" : "text-body-sm"} ${needsAttention(status) ? "text-destructive" : "text-muted-foreground"}`}
    >
      <span
        aria-hidden="true"
        className="size-1.5 shrink-0 rounded-full bg-current"
      />
      {statusLabel(status)}
    </span>
  );
}
