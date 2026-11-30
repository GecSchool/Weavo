import type { ActiveSchema } from "@/features/projects/types/activeSchema";
import type { Candidate } from "../types/analysis";
import { describeSchemaChange } from "./schemaChanges";
import { includedRules } from "./analysisReviewData";
import { usePublishedSamples } from "./useAnalysisReview";

export function useAnalysisApproval(
  projectId: string,
  active: ActiveSchema | null | undefined,
  candidate: Candidate,
  compare: boolean,
) {
  const published = usePublishedSamples(
    projectId,
    active?.schemaVersion,
    compare,
  );
  const change = active && describeSchemaChange(active, candidate);
  return {
    published,
    changes: change?.changes ?? [],
    replacesVersion: change?.replacesVersion ?? false,
    draftVersion: change?.draftVersion,
    excluded: candidate.excluded_project_source_ids,
    included: includedRules(candidate),
    retryPublished: () => void published.refetch(),
  };
}
