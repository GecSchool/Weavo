import type { ReactNode } from "react";
import { RequireSession } from "@/features/auth/components/RequireSession";
import { ProjectCreationProgressBoundary } from "@/features/projects/components/ProjectCreationProgressBoundary";

export default function ProjectsLayout({ children }: { children: ReactNode }) {
  return (
    <RequireSession>
      <ProjectCreationProgressBoundary>
        {children}
      </ProjectCreationProgressBoundary>
    </RequireSession>
  );
}
