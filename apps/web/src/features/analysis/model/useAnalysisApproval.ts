import type { ActiveSchema } from "@/features/projects/types/activeSchema";
import type { Candidate } from "../types/analysis";
import { compareFields } from "./schemaChanges";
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
    active?.schema_version,
    compare,
  );
  const changes = active ? compareFields(active, candidate) : [];
  const replacesVersion = changes.some(({ structural }) => structural);
  return {
    published,
    changes,
    replacesVersion,
    draftVersion: active && active.schema_version + (replacesVersion ? 1 : 0),
    excluded: candidate.excluded_project_source_ids,
    included: includedRules(candidate),
    retryPublished: () => void published.refetch(),
  };
}
