"use client";

import { useWorkspaceProjectDetails } from "../model/useProjectDetails";
import { ProjectPageContext } from "../model/projectPageContext";
import type { ReactNode } from "react";
import { useCurrentAccount } from "@/features/auth/model/useCurrentAccount";
import { useRememberLastProject } from "../model/lastProject";
import { projectWorkspaceName } from "../model/useProjectDetails";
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

  const project = useWorkspaceProjectDetails(projectId, section);
  useRememberLastProject(
    viewer.data?.userId,
    project.isSuccess ? project.data.id : undefined,
  );

  const name = projectWorkspaceName(project);
  return (
    <ProjectWorkspace
      projectId={projectId}
      name={name}
      section={section}
      viewer={viewer.data?.name}
    >
      <ProjectPageContext.Provider value={{ project, viewer }}>
        {children}
      </ProjectPageContext.Provider>
    </ProjectWorkspace>
  );
}
