import {
  projectSectionDescriptions,
  projectSections,
} from "@/features/projects/model/projectLinks";
import { CollectionSettings } from "@/features/projects/components/CollectionSettings";
import { ProjectPageWorkspace } from "@/features/projects/components/ProjectPageWorkspace";
import { PageHeading } from "@/shared/components/PageHeading";

export default async function ProjectCollectionSettingsPage({
  params,
}: PageProps<"/projects/[projectId]/collection-settings">) {
  const { projectId } = await params;
  return (
    <ProjectPageWorkspace projectId={projectId} section="Collection settings">
      <div className="grid max-w-workspace-content gap-8 lg:pt-6">
        <PageHeading
          prominent
          title={projectSections["collection-settings"].title}
          description={projectSectionDescriptions["collection-settings"]}
        />
        <CollectionSettings key={projectId} projectId={projectId} />
      </div>
    </ProjectPageWorkspace>
  );
}
