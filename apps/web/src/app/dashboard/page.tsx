import { RequireSession } from "@/features/auth/components/RequireSession";
import { DashboardEntry } from "@/features/projects/components/DashboardEntry";
import { ProjectDashboardPending } from "@/features/projects/components/ProjectDashboardPending";

export default function DashboardEntryPage() {
  return (
    <RequireSession
      checkingFallback={
        <ProjectDashboardPending label="Checking your session…" />
      }
    >
      <DashboardEntry />
    </RequireSession>
  );
}
