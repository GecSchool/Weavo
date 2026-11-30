import { ProjectDashboardOverviewPending } from "./ProjectDashboardOverviewPending";
import { ProjectWorkspace } from "./ProjectWorkspace";

export function ProjectDashboardPending({ label }: { label: string }) {
  return (
    <ProjectWorkspace section="Dashboard">
      <div className="max-w-workspace-content">
        <ProjectDashboardOverviewPending label={label} />
      </div>
    </ProjectWorkspace>
  );
}
