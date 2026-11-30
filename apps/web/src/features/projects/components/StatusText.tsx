import { StatusDot } from "@/shared/components/ui/StatusDot";
import { needsAttention, statusLabel } from "../model/collectionStatus";

export function StatusText({
  status,
  size = "xs",
}: {
  status: string;
  size?: "xs" | "sm";
}) {
  return (
    <StatusDot
      size={size}
      className={
        needsAttention(status) ? "text-destructive" : "text-muted-foreground"
      }
    >
      {statusLabel(status)}
    </StatusDot>
  );
}
