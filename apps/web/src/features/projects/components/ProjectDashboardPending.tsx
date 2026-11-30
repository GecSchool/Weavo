import { WorkspaceShell } from "@/shared/components/WorkspaceShell";
import { projectSections } from "../model/projectLinks";
import { ProjectDashboardOverviewPending } from "./ProjectDashboardOverviewPending";

export function ProjectDashboardPending({ label }: { label: string }) {
  return (
    <WorkspaceShell
      loading
      navigation={Object.values(projectSections).map(({ title }) => (
        <span
          key={title}
          role="link"
          aria-disabled="true"
          aria-current={title === "Dashboard" ? "page" : undefined}
          className={
            title === "Dashboard"
              ? "flex min-h-workspace-nav-row items-center rounded-md bg-neutral-922 px-3 text-label-sm font-semibold"
              : "flex min-h-workspace-nav-row items-center rounded-md px-3 text-label-sm text-muted-foreground"
          }
        >
          {title}
        </span>
      ))}
    >
      <div className="max-w-workspace-content">
        <ProjectDashboardOverviewPending label={label} />
      </div>
    </WorkspaceShell>
  );
}
