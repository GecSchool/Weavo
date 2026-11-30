import {
  projectSectionDescriptions,
  projectSections,
} from "@/features/projects/model/projectLinks";
import { PageHeading } from "@/shared/components/PageHeading";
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
        <PageHeading
          title={projectSections["settings"].title}
          description={projectSectionDescriptions["settings"]}
        />
      }
    >
      <ProjectGeneralSettings />
      <ProjectNotificationSettings />
      <ProjectSourcesSettings />
      <ProjectDeletion />
    </ProjectSettings>
  );
}
