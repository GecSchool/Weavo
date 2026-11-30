import type { AnalysisSnapshot, SourceChange } from "../types/analysis";
import {
  analysisSourceReview,
  type SourceRetryStatus,
} from "./analysisSourceReview";
import { sourceName, toggleExcludedSource } from "./analysisReviewData";
import { completeHttpUrl } from "@/shared/model/completeHttpUrl";
import {
  checkPublicListUrl,
  INVALID_PUBLIC_LIST_URL,
  publicListUrl,
} from "@/shared/model/publicListUrl";
import type { ProjectSource } from "@/features/projects/types/projectApi";
export function validateSourceUrl(input: string, sources: ProjectSource[]) {
  const value = completeHttpUrl(input);
  const result = checkPublicListUrl(value, (url) =>
    sources.some(({ listUrl }) => publicListUrl(listUrl) === url),
  );
  if (result.kind === "invalid") return { error: INVALID_PUBLIC_LIST_URL };
  if (result.kind === "duplicate")
    return { error: "This URL is already in the project." };
  return { value };
}

export function sourceDraftReview({
  snapshot,
  sources,
  retries,
  addedSourceIds,
  removed,
  excluded,
  selectedSource,
  pendingChange,
  retryDisabled,
  disabled,
}: {
  snapshot: AnalysisSnapshot;
  sources: ProjectSource[];
  retries: SourceRetryStatus[];
  addedSourceIds: string[];
  removed: string[];
  excluded: string[];
  selectedSource?: string;
  pendingChange?: SourceChange;
  retryDisabled: boolean;
  disabled: boolean;
}) {
  const review = analysisSourceReview(
    snapshot,
    retries,
    retryDisabled,
    removed,
  );
  const connected = new Map(sources.map((source) => [source.id, source]));
  const analysisRows = new Map(review.rows.map((row) => [row.id, row]));
  const urls = new Map(sources.map((source) => [source.id, source.listUrl]));
  for (const rule of snapshot.candidate?.source_rules ?? []) {
    urls.set(rule.project_source_id, rule.navigation.list_url);
  }
  for (const { id } of review.rows) {
    if (!urls.has(id))
      urls.set(id, sourceName(id, sources, snapshot.candidate));
  }

  const rows = [...urls]
    .sort(
      ([left], [right]) =>
        Number(right === selectedSource) - Number(left === selectedSource),
    )
    .map(([id, url]) => {
      const source = connected.get(id);
      const row = analysisRows.get(id);
      const markedForRemoval = removed.includes(id);
      const isExcluded = excluded.includes(id);
      const queued = markedForRemoval || isExcluded;
      const adding = pendingChange?.kind === "add" && pendingChange.url === url;
      const added = adding || !source || addedSourceIds.includes(id);
      const removing =
        pendingChange?.kind === "remove" && pendingChange.sourceId === id;
      const draftStatus = markedForRemoval
        ? "Pending removal"
        : isExcluded
          ? "Excluded in draft"
          : added
            ? "Added in draft"
            : "Included";
      const detailStatus = row?.failed
        ? "Failed"
        : row?.source.status === "SUCCEEDED"
          ? "Complete"
          : row
            ? "Analysis pending"
            : "Not analyzed in this draft";
      return {
        id,
        url,
        analysis: row?.source,
        adding,
        removing,
        connected: !added,
        draftStatus,
        detailStatus,
        retry: row?.retry,
        retryAction:
          row?.failed && !queued ? { disabled: row.retryDisabled } : undefined,
        inclusionAction:
          row?.mayChangeInclusion && !markedForRemoval
            ? {
                include: row.sourceExcluded,
                disabled: retryDisabled,
                change: toggleExcludedSource(excluded, id),
              }
            : undefined,
        removalAction: source && !queued ? { source, disabled } : undefined,
      };
    });

  return { rows, pendingRetries: review.pendingRetries };
}
