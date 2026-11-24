import { dashboardTitle, muted } from "@/shared/components/workspaceStyles";
import { ProjectDeletion } from "@/features/projects/components/ProjectDeletion";
import { ProjectSourcesSettings } from "@/features/projects/components/ProjectSourcesSettings";
import { ProjectNotificationSettings } from "@/features/projects/components/ProjectNotificationSettings";
import { ProjectGeneralSettings } from "@/features/projects/components/ProjectGeneralSettings";
import { ProjectSettings } from "@/features/projects/components/ProjectSettings";

export default async function ProjectSettingsPage({
  params,
  searchParams,
}: PageProps<"/projects/[projectId]/settings">) {
  const [{ projectId }, query] = await Promise.all([params, searchParams]);
  return (
    <ProjectSettings
      key={projectId}
      projectId={projectId}
      sourceId={typeof query.source === "string" ? query.source : undefined}
      heading={
        <header className="grid gap-2">
          <h1 className={dashboardTitle}>Project settings</h1>
          <p className={muted}>
            Manage your project, sources and notifications.
          </p>
        </header>
      }
    >
      <ProjectGeneralSettings />
      <ProjectNotificationSettings />
      <ProjectSourcesSettings />
      <ProjectDeletion />
    </ProjectSettings>
  );
}
