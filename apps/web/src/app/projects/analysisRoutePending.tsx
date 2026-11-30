import { AnalysisReviewPending } from "@/features/analysis/components/AnalysisReviewPending";

export function renderAnalysisRoutePending(pathname: string, label: string) {
  const match = pathname.match(/^\/projects\/([^/]+)\/analyses\/[^/]+\/?$/);
  if (!match) return null;

  return <AnalysisReviewPending projectId={match[1]} label={label} />;
}
