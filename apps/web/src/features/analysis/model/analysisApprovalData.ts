import type { ProjectSource } from "@/features/projects/types/projectApi";
import type {
  AnalysisSnapshot,
  Candidate,
  SourceRule,
} from "../types/analysis";
import { includedRules } from "./analysisReviewData";

export function compareApprovalSources(
  sources: ProjectSource[],
  included: SourceRule[],
  addedIds: string[],
  removedIds: string[],
  excludedIds: string[],
) {
  const added = new Set(addedIds);
  const removed = new Set(removedIds);
  const currentIds = new Set(
    sources.filter(({ id }) => !added.has(id)).map(({ id }) => id),
  );
  return {
    connected: currentIds.size,
    included: included.length,
    added: included.filter(
      ({ project_source_id }) => !currentIds.has(project_source_id),
    ).length,
    removals: removed.size,
    excluded: excludedIds.filter((id) => !removed.has(id)).length,
  };
}

export function draftResponseSamples(
  snapshot: AnalysisSnapshot,
  candidate: Candidate,
) {
  const keys = new Map(
    candidate.fields.map(({ field_id, api_name }) => [field_id, api_name]),
  );
  const included = new Set(
    includedRules(candidate).map(({ project_source_id }) => project_source_id),
  );
  return snapshot.sources
    .filter(({ project_source_id }) => included.has(project_source_id))
    .flatMap(({ samples }) => samples)
    .filter(
      ({ fields }) =>
        fields.length && fields.every(({ status }) => status !== "FAILED"),
    )
    .map(({ fields }) =>
      Object.fromEntries(
        fields.flatMap(({ field_id, status, value }) => {
          const key = keys.get(field_id);
          return key === undefined
            ? []
            : [[key, status === "ABSENT" ? null : value]];
        }),
      ),
    );
}
