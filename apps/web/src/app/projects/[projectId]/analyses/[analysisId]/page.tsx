import { AnalysisReview } from "@/features/analysis/components/AnalysisReview";
import { AnalysisReviewStatus } from "@/features/analysis/components/AnalysisReviewStatus";
import { AnalysisDraftReview } from "@/features/analysis/components/AnalysisDraftReview";
import { muted } from "@/features/analysis/components/reviewStyles";

export default async function ProjectAnalysisPage({
  params,
  searchParams,
}: PageProps<"/projects/[projectId]/analyses/[analysisId]">) {
  const [{ projectId, analysisId }, query] = await Promise.all([
    params,
    searchParams,
  ]);
  return (
    <AnalysisReview
      key={`${projectId}:${analysisId}`}
      projectId={projectId}
      analysisId={analysisId}
      manageSources={query.manage === "sources"}
      selectedSource={
        typeof query.source === "string" ? query.source : undefined
      }
    >
      <AnalysisReviewStatus />
      <AnalysisDraftReview>
        <p className={muted}>
          Review the sources, fields and collection rules before approval.
        </p>
      </AnalysisDraftReview>
    </AnalysisReview>
  );
}
