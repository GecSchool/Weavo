"use client";

import type { ReactNode } from "react";
import { useCurrentAccount } from "@/features/auth/model/useCurrentAccount";
import {
  projectWorkspaceName,
  useProjectDetails,
} from "../model/useProjectDetails";
import { ProjectWorkspace } from "./ProjectWorkspace";

export function ProjectPageWorkspace({
  projectId,
  section,
  children,
}: {
  projectId: string;
  section: Parameters<typeof ProjectWorkspace>[0]["section"];
  children: ReactNode;
}) {
  const viewer = useCurrentAccount();
  const project = useProjectDetails(projectId);
  const name = projectWorkspaceName(project);
  return (
    <ProjectWorkspace
      projectId={projectId}
      name={name}
      section={section}
      viewer={viewer.data?.name}
    >
      {children}
    </ProjectWorkspace>
  );
}
