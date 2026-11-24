import type { AnalysisSnapshot } from "../types/analysis";

export function sourceRemovalImpact(
  snapshot: AnalysisSnapshot | undefined,
  previousIds: string[],
  checking: boolean,
) {
  const preview = snapshot?.source_removal_preview;
  const current =
    preview?.revision === snapshot?.candidate_revision ? preview : null;
  const ids =
    preview === undefined
      ? previousIds
      : (preview?.sources.map(({ project_source_id }) => project_source_id) ??
        []);
  const sources = ids.map((sourceId) => {
    const result = current?.sources.find(
      ({ project_source_id }) => project_source_id === sourceId,
    );
    return {
      sourceId,
      recordCount: result?.status === "READY" ? result.record_count : null,
    };
  });
  return {
    sources,
    checking: sources.length > 0 && checking,
    ready:
      sources.length === 0 ||
      (!checking && sources.every(({ recordCount }) => recordCount !== null)),
    removalOnly: current?.removal_only === true,
  };
}
