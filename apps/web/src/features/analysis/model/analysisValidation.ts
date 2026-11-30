import type { AnalysisSnapshot } from "../types/analysis";

export function validationMatches(
  snapshot: AnalysisSnapshot,
  allowEmptyRemoval = false,
) {
  if (
    snapshot.status !== "READY" ||
    snapshot.validation_status !== "PASSED" ||
    snapshot.candidate_revision < 1 ||
    !snapshot.candidate
  )
    return false;
  const candidate = snapshot.candidate;
  const included = candidate.source_rules.filter(
    (rule) =>
      !candidate.excluded_project_source_ids.includes(rule.project_source_id),
  );
  return (
    (included.length > 0 || allowEmptyRemoval) &&
    included.every(({ project_source_id }) => {
      const result = snapshot.sources.find(
        (source) => source.project_source_id === project_source_id,
      );
      return (
        result?.status === "SUCCEEDED" &&
        result.validation_revision === snapshot.candidate_revision
      );
    })
  );
}
