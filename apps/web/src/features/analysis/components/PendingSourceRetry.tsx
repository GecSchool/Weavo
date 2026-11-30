import { Button } from "@/shared/components/ui/Button";
import type { SourceRetryStatus } from "../model/analysisSourceReview";
import { muted } from "./reviewStyles";

export function PendingSourceRetry({
  retry,
  compact = false,
  runningLabel = "Checking the source job before the draft can be approved.",
}: {
  retry: SourceRetryStatus;
  compact?: boolean;
  runningLabel?: string;
}) {
  const status = retry.error
    ? "Source job status unavailable."
    : compact || retry.settled
      ? "Checking the updated draft…"
      : runningLabel;
  const refresh = retry.error ? (
    <Button
      size="sm"
      variant={compact ? "ghost" : "outline"}
      onClick={retry.refresh}
    >
      Refresh source status
    </Button>
  ) : null;

  if (compact)
    return (
      <p role="status" className={muted}>
        {status}
        {refresh}
      </p>
    );

  return (
    <div className="grid justify-items-start gap-2">
      <p className={muted} role="status">
        {status}
      </p>
      {refresh}
    </div>
  );
}
