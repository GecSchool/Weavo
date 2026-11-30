"use client";

import { usePathname } from "next/navigation";
import type { ReactNode } from "react";
import { RequireSession } from "@/features/auth/components/RequireSession";
import { ProjectRoutePending } from "@/app/projects/ProjectRoutePending";
import { ProjectCreationProgressBoundary } from "@/features/projects/components/ProjectCreationProgressBoundary";

export default function ProjectsLayout({ children }: { children: ReactNode }) {
  const pathname = usePathname();
  return (
    <RequireSession
      checkingFallback={
        <ProjectRoutePending
          pathname={pathname}
          label="Checking your session…"
        />
      }
    >
      <ProjectCreationProgressBoundary>
        {children}
      </ProjectCreationProgressBoundary>
    </RequireSession>
  );
}
