import {
  projectSectionDescriptions,
  projectSections,
} from "@/features/projects/model/projectLinks";
import { ProjectRecords } from "@/features/data/components/ProjectRecords";
import { ProjectPageWorkspace } from "@/features/projects/components/ProjectPageWorkspace";
import { PageHeading } from "@/shared/components/PageHeading";

export default async function ProjectDataPage({
  params,
}: PageProps<"/projects/[projectId]/data">) {
  const { projectId } = await params;
  return (
    <ProjectPageWorkspace projectId={projectId} section="Data">
      <div className="grid min-w-0 max-w-workspace-content grid-cols-1 gap-8 lg:pt-6">
        <PageHeading
          title={projectSections["data"].title}
          description={projectSectionDescriptions["data"]}
        />
        <ProjectRecords key={projectId} projectId={projectId} />
      </div>
    </ProjectPageWorkspace>
  );
}
