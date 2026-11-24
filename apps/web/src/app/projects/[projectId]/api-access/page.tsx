import { ProjectApiEndpoint } from "@/features/data/components/ProjectApiEndpoint";
import { ProjectApiKeySection } from "@/features/data/components/ProjectApiKeySection";
import { ProjectPageWorkspace } from "@/features/projects/components/ProjectPageWorkspace";
import { dashboardTitle, muted } from "@/shared/components/workspaceStyles";

export default async function ProjectApiAccessPage({
  params,
}: PageProps<"/projects/[projectId]/api-access">) {
  const { projectId } = await params;
  return (
    <ProjectPageWorkspace projectId={projectId} section="API access">
      <div className="grid max-w-workspace-content gap-8">
        <header className="grid gap-2">
          <h1 className={dashboardTitle}>API access</h1>
          <p className={muted}>
            Use your project data in external applications.
          </p>
        </header>
        <ProjectApiEndpoint
          key={`endpoint:${projectId}`}
          projectId={projectId}
        />
        <ProjectApiKeySection key={`keys:${projectId}`} projectId={projectId} />
      </div>
    </ProjectPageWorkspace>
  );
}
