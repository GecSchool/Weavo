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
    <>
      <Button
        size="sm"
        variant="ghost"
        className="col-start-2 row-start-1 w-20"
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
        <span
          role="alert"
          className="col-span-full row-start-2 text-body-xs text-destructive"
        >
          Copy failed. Select the text to copy it.
        </span>
      )}
    </>
  );
}
