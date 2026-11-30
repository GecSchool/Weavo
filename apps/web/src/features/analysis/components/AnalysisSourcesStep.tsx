import type { ReactNode } from "react";
import { AnalysisSourcesPending } from "./AnalysisSourcesPending";

export function AnalysisSourcesStep({
  awaitingDraftKind,
  pendingSourceKeys,
  sourcesSection,
}: {
  awaitingDraftKind: boolean;
  pendingSourceKeys: string[];
  sourcesSection?: ReactNode;
}) {
  return (
    <>
      {awaitingDraftKind ? (
        <AnalysisSourcesPending sourceKeys={pendingSourceKeys} />
      ) : (
        sourcesSection
      )}
    </>
  );
}
