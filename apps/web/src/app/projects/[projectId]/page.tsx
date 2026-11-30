import { readDashboardView } from "@/features/projects/model/projectLinks";
import { ProjectOverview } from "@/features/projects/components/ProjectOverview";
import { SourceCollectionDetails } from "@/features/projects/components/SourceCollectionDetails";
import { CollectionTask } from "@/features/projects/components/CollectionTask";
import { ProjectPageWorkspace } from "@/features/projects/components/ProjectPageWorkspace";
import { ProjectActivity } from "@/features/projects/components/ProjectActivity";

export default async function ProjectDashboardPage({
  params,
  searchParams,
}: PageProps<"/projects/[projectId]">) {
  const [{ projectId }, query] = await Promise.all([params, searchParams]);
  return (
    <ProjectPageWorkspace projectId={projectId} section="Dashboard">
      <ProjectActivity
        overview={<ProjectOverview />}
        source={<SourceCollectionDetails />}
        task={<CollectionTask />}
        key={projectId}
        projectId={projectId}
        view={readDashboardView(query)}
      />
    </ProjectPageWorkspace>
  );
}
