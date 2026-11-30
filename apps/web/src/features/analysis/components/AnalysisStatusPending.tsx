import { OperationProgress } from "@/shared/components/ui/OperationProgress";
import { AnalysisStatusFrame } from "./AnalysisStatusFrame";
import { muted } from "./reviewStyles";

export function AnalysisStatusPending({
  viewer,
  dashboard,
  context,
}: {
  viewer?: string;
  dashboard?: string;
  context?: string;
}) {
  return (
    <AnalysisStatusFrame viewer={viewer} dashboard={dashboard}>
      <OperationProgress
        title="Analysis in progress"
        context={context}
        description="Checking your sources and suggesting common fields."
      />
      <p className={muted}>
        You can return to this analysis from your dashboard.
      </p>
    </AnalysisStatusFrame>
  );
}
