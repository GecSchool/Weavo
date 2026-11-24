import { CollectionSettings } from "@/features/projects/components/CollectionSettings";
import { ProjectPageWorkspace } from "@/features/projects/components/ProjectPageWorkspace";
import { dashboardTitle, muted } from "@/shared/components/workspaceStyles";

export default async function ProjectCollectionSettingsPage({
  params,
}: PageProps<"/projects/[projectId]/collection-settings">) {
  const { projectId } = await params;
  return (
    <ProjectPageWorkspace projectId={projectId} section="Collection settings">
      <div className="grid max-w-workspace-content gap-8">
        <header className="grid gap-2">
          <h1 className={dashboardTitle}>Collection settings</h1>
          <p className={muted}>
            Review the configuration currently used by your project.
          </p>
        </header>
        <CollectionSettings key={projectId} projectId={projectId} />
      </div>
    </ProjectPageWorkspace>
  );
}
