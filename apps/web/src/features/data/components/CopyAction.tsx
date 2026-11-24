import { useState } from "react";
import { Button } from "@/shared/components/ui/Button";

export function CopyAction({ value, label }: { value: string; label: string }) {
  const [status, setStatus] = useState<"idle" | "copied" | "failed">("idle");
  async function copy() {
    try {
      await navigator.clipboard.writeText(value);
      setStatus("copied");
    } catch {
      setStatus("failed");
    }
  }
  return (
    <div className="grid justify-items-start gap-1">
      <Button
        size="sm"
        variant="ghost"
        aria-label={label}
        onClick={() => void copy()}
      >
        {status === "copied" ? "Copied" : "Copy"}
      </Button>
      {status === "copied" && (
        <span className="sr-only" role="status">
          Copied to clipboard.
        </span>
      )}
      {status === "failed" && (
        <span role="alert" className="text-body-xs text-destructive">
          Copy failed. Select the text to copy it.
        </span>
      )}
    </div>
  );
}
