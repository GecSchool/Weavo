import { muted } from "@/shared/components/workspaceStyles";
import type { DraftStartResult } from "../model/useOpenProjectDraft";

export function DraftStartNotice({
  kind,
  failed,
}: {
  kind?: DraftStartResult["kind"];
  failed: boolean;
}) {
  if (kind === "missing") {
    return (
      <p className={muted} role="status">
        There is no current draft.
      </p>
    );
  }
  if (!failed && kind !== "unconfirmed") return null;
  return (
    <p className="m-0 text-body-sm text-destructive" role="alert">
      {kind === "unconfirmed"
        ? "We couldn’t confirm whether a draft was opened. Check for it before trying again."
        : "We couldn’t open the draft. Check the project state and try again."}
    </p>
  );
}
