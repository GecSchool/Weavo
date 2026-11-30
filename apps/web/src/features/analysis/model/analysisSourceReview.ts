import type { AnalysisSnapshot } from "../types/analysis";

export type SourceRetryStatus = {
  sourceId: string;
  result?: string;
  error: boolean;
  settled: boolean;
  refresh: () => void;
};

export function analysisSourceReview(
  snapshot: AnalysisSnapshot,
  retries: SourceRetryStatus[],
  disabled: boolean,
  removalIds: string[],
) {
  const { candidate } = snapshot;
  const excluded = candidate?.excluded_project_source_ids ?? [];
  const pendingRetries = retries.filter(
    ({ sourceId }) =>
      !snapshot.sources.some(
        ({ project_source_id }) => project_source_id === sourceId,
      ),
  );
  const rows = snapshot.sources.map((source) => {
    const id = source.project_source_id;
    const retry = retries.find((item) => item.sourceId === id);
    const sourceExcluded = excluded.includes(id);
    const failed = source.status === "FAILED" || Boolean(source.error);
    return {
      source,
      id,
      retry,
      sourceExcluded,
      failed,
      retryDisabled: disabled || !!retry,
      mayChangeInclusion:
        !!candidate && (failed || sourceExcluded) && !removalIds.includes(id),
    };
  });
  return { candidate, excluded, pendingRetries, rows };
}
