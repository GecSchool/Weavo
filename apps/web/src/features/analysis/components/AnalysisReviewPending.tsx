import { ProjectWorkspace } from "@/features/projects/components/ProjectWorkspace";
import { workspaceTitle } from "@/shared/components/workspaceStyles";
import { Skeleton } from "@/shared/components/ui/Skeleton";
import { AnalysisReviewSteps } from "./AnalysisReviewSteps";
import { AnalysisSourcesPending } from "./AnalysisSourcesPending";
import { initialReviewIntro, muted } from "./reviewStyles";

export function AnalysisReviewPending({
  projectId,
  name = "Project",
  viewer,
  sourceKeys,
  label = "Checking the latest analysis status.",
}: {
  projectId: string;
  name?: string;
  viewer?: string;
  sourceKeys?: string[];
  label?: string;
}) {
  return (
    <ProjectWorkspace
      projectId={viewer ? projectId : undefined}
      name={name}
      section="Collection settings"
      viewer={viewer}
    >
      <div className="grid min-w-0 max-w-workspace-content gap-6">
        <div className="grid content-start gap-2 lg:min-h-analysis-review-heading">
          <p className="m-0 text-body-xs-relaxed text-muted-foreground">
            INITIAL ANALYSIS / DRAFT
          </p>
          <h1 className={workspaceTitle}>Review analysis</h1>
          <p className={muted}>{initialReviewIntro}</p>
        </div>
        <p className="sr-only" role="status">
          {label}
        </p>
        <div className="flex min-h-16 items-center rounded-lg bg-secondary px-5 py-4">
          <Skeleton className="h-5 w-36" />
        </div>
        <AnalysisReviewSteps step={0} compact />
        <AnalysisSourcesPending sourceKeys={sourceKeys} />
      </div>
    </ProjectWorkspace>
  );
}
