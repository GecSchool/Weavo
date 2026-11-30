import { Drawer } from "@/shared/components/ui/Drawer";
import { analysisIssueText } from "../model/analysisFeedback";
import type { AnalysisSource } from "../types/analysis";
import { SourceName } from "./SourceName";

export function AnalysisSourceDetails({
  source,
  label,
  status,
  close,
  open,
  onExitComplete,
}: {
  source?: AnalysisSource;
  label: string;
  status: string;
  close: () => void;
  open: boolean;
  onExitComplete: () => void;
}) {
  return (
    <Drawer
      open={open}
      onExitComplete={onExitComplete}
      onOpenChange={(open) => {
        if (!open) close();
      }}
      title="Source details"
    >
      <dl className="m-0 mt-6 grid min-w-0 gap-5 text-body-sm">
        <div className="grid gap-1">
          <dt className="text-body-xs text-muted-foreground">Source URL</dt>
          <dd className="m-0">
            <SourceName label={label} />
          </dd>
        </div>
        <div className="grid gap-1">
          <dt className="text-body-xs text-muted-foreground">
            Analysis status
          </dt>
          <dd className="m-0">{status}</dd>
        </div>
        {source?.error && (
          <div className="grid gap-1">
            <dt className="text-body-xs text-muted-foreground">Issue</dt>
            <dd className="m-0">{analysisIssueText(source.error)}</dd>
          </div>
        )}
        <div className="grid gap-1">
          <dt className="text-body-xs text-muted-foreground">
            Available samples
          </dt>
          <dd className="m-0">{source?.samples.length ?? "—"}</dd>
        </div>
      </dl>
    </Drawer>
  );
}
