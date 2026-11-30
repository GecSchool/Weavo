import { AnalysisReview } from "@/features/analysis/components/AnalysisReview";
import { muted } from "@/features/analysis/components/reviewStyles";

export default async function ProjectAnalysisPage({
  params,
}: PageProps<"/projects/[projectId]/analyses/[analysisId]">) {
  const { projectId, analysisId } = await params;
  return (
    <AnalysisReview
      key={`${projectId}:${analysisId}`}
      projectId={projectId}
      analysisId={analysisId}
    >
      <p className={muted}>
        Review the sources, fields and collection rules before approval.
      </p>
    </AnalysisReview>
  );
}
