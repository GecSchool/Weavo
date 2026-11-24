import { ProjectRecords } from "@/features/data/components/ProjectRecords";
import { ProjectPageWorkspace } from "@/features/projects/components/ProjectPageWorkspace";
import { dashboardTitle, muted } from "@/shared/components/workspaceStyles";

export default async function ProjectDataPage({
  params,
}: PageProps<"/projects/[projectId]/data">) {
  const { projectId } = await params;
  return (
    <ProjectPageWorkspace projectId={projectId} section="Data">
      <div className="grid min-w-0 max-w-workspace-content grid-cols-1 gap-8">
        <header className="grid gap-2">
          <h1 className={dashboardTitle}>Data</h1>
          <p className={muted}>Browse the records available in this project.</p>
        </header>
        <ProjectRecords key={projectId} projectId={projectId} />
      </div>
    </ProjectPageWorkspace>
  );
}
