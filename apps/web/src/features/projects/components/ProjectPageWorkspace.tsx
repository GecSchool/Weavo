"use client";

import { ProjectPageContext } from "../model/projectPageContext";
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

  const project = useProjectDetails(projectId, ({ state }) => {
    if (section === "Dashboard")
      return state.status === "error" ? false : 8_000;
    if (section === "Data" || section === "API access")
      return state.status === "success" ? 8_000 : false;
    return false;
  });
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
