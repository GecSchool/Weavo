import type { ProjectSource } from "@/features/projects/types/projectApi";
import {
  compareApprovalSources,
  draftResponseSamples,
} from "./analysisApprovalData";
import type { ActiveSchema } from "@/features/projects/types/activeSchema";
import type { AnalysisSnapshot, Candidate } from "../types/analysis";
import { describeSchemaChange } from "./schemaChanges";
import { includedRules } from "./analysisReviewData";
import { usePublishedSamples } from "./useAnalysisReview";

export function useAnalysisApproval(
  projectId: string,
  active: ActiveSchema | null | undefined,
  candidate: Candidate,
  compare: boolean,
  {
    snapshot,
    sources,
    addedSourceIds,
    removedSourceIds,
    draftSamplesReady,
  }: {
    snapshot: AnalysisSnapshot;
    sources: ProjectSource[];
    addedSourceIds: string[];
    removedSourceIds: string[];
    draftSamplesReady: boolean;
  },
) {
  const published = usePublishedSamples(
    projectId,
    active?.schemaVersion,
    compare,
  );
  const change = active && describeSchemaChange(active, candidate);
  const included = includedRules(candidate);
  const excluded = candidate.excluded_project_source_ids;
  return {
    published,
    changes: change?.changes ?? [],
    replacesVersion: change?.replacesVersion ?? false,
    draftVersion: change?.draftVersion,
    excluded,
    included,
    sourceComparison: compareApprovalSources(
      sources,
      included,
      addedSourceIds,
      removedSourceIds,
      excluded,
    ),
    draftRecords:
      compare && draftSamplesReady
        ? draftResponseSamples(snapshot, candidate)
        : undefined,
    retryPublished: () => void published.refetch(),
  };
}
