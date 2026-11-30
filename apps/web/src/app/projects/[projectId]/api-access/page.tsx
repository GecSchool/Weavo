import {
  projectSectionDescriptions,
  projectSections,
} from "@/features/projects/model/projectLinks";
import { ProjectApiEndpoint } from "@/features/data/components/ProjectApiEndpoint";
import { ProjectApiKeySection } from "@/features/data/components/ProjectApiKeySection";
import { ProjectPageWorkspace } from "@/features/projects/components/ProjectPageWorkspace";
import { PageHeading } from "@/shared/components/PageHeading";

export default async function ProjectApiAccessPage({
  params,
}: PageProps<"/projects/[projectId]/api-access">) {
  const { projectId } = await params;
  return (
    <ProjectPageWorkspace projectId={projectId} section="API access">
      <div className="grid max-w-workspace-content gap-8 lg:pt-6">
        <PageHeading
          title={projectSections["api-access"].title}
          description={projectSectionDescriptions["api-access"]}
        />
        <ProjectApiEndpoint
          key={`endpoint:${projectId}`}
          projectId={projectId}
        />
        <ProjectApiKeySection key={`keys:${projectId}`} projectId={projectId} />
      </div>
    </ProjectPageWorkspace>
  );
}
