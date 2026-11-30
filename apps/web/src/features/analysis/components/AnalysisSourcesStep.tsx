import type { ComponentProps, ReactNode } from "react";
import { DraftSourceAddition } from "./DraftSourceAddition";

export function AnalysisSourcesStep({
  pendingSources,
  step,
  sourcesSection,
  initialSourceAddition,
  sourceChanges,
}: {
  pendingSources?: ReactNode;
  step: number;
  sourcesSection?: ReactNode;
  initialSourceAddition?: ComponentProps<typeof DraftSourceAddition> | null;
  sourceChanges?: ReactNode;
}) {
  return (
    <>
      {pendingSources ?? sourcesSection}
      {step === 0 && initialSourceAddition && (
        <DraftSourceAddition {...initialSourceAddition} />
      )}
      {!pendingSources && step === 0 && sourceChanges}
    </>
  );
}
