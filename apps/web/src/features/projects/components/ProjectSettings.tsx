"use client";

import { muted } from "@/shared/components/workspaceStyles";
import { RetryNotice } from "@/shared/components/RetryNotice";
import { useCurrentAccount } from "@/features/auth/model/useCurrentAccount";
import { ProjectWorkspace } from "./ProjectWorkspace";
import type { ReactNode } from "react";
import { ProjectSettingsContext } from "../model/projectSettingsContext";
import { useProjectSettingsEditor } from "../model/useProjectSettingsEditor";

export function ProjectSettings({
  projectId,
  sourceId,
  heading,
  children,
}: {
  projectId: string;
  sourceId?: string;
  heading: ReactNode;
  children: ReactNode;
}) {
  const viewer = useCurrentAccount();
  const editor = useProjectSettingsEditor(projectId, sourceId);
  const { project } = editor;
  return (
    <ProjectWorkspace
      projectId={projectId}
      name={project?.name ?? "Project"}
      section="Project settings"
      viewer={viewer.data?.name}
      onNavigate={editor.onNavigate}
    >
      <div className="grid max-w-workspace-content gap-8">
        {heading}
        {editor.projectQuery.isError ? (
          <RetryNotice
            text="We couldn’t load project settings."
            retry={editor.retryProject}
          />
        ) : project ? (
          <ProjectSettingsContext.Provider value={{ ...editor, project }}>
            {children}
          </ProjectSettingsContext.Provider>
        ) : (
          <p className={muted} role="status">
            Loading project settings…
          </p>
        )}
      </div>
    </ProjectWorkspace>
  );
}
