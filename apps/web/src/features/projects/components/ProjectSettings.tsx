"use client";

import { LoadingPlaceholder } from "@/shared/components/LoadingPlaceholder";
import { Skeleton } from "@/shared/components/ui/Skeleton";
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
        {editor.projectFailed ? (
          <RetryNotice
            text="We couldn’t load project settings."
            retry={editor.retryProject}
          />
        ) : project ? (
          <ProjectSettingsContext.Provider value={editor.sections}>
            {children}
          </ProjectSettingsContext.Provider>
        ) : (
          <LoadingPlaceholder label="Loading project settings…">
            <div className="grid gap-8">
              <div className="grid gap-3">
                <Skeleton className="h-5 w-24" />
                <Skeleton className="h-9 w-full max-w-project-create" />
                <Skeleton className="h-4 w-1/2" />
              </div>
              <div className="grid gap-3">
                <Skeleton className="h-5 w-32" />
                <Skeleton className="h-9 w-1/3" />
              </div>
              <div className="grid gap-3">
                <Skeleton className="h-5 w-24" />
                <Skeleton className="h-10 w-full" />
              </div>
            </div>
          </LoadingPlaceholder>
        )}
      </div>
    </ProjectWorkspace>
  );
}
