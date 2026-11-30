"use client";

import { useAccountWorkspaceProject } from "../model/useAccountWorkspaceProject";
import type { AccountSettingsFrameProps } from "@/features/auth/model/accountSettingsFrameContext";
import { WorkspaceShell } from "@/shared/components/WorkspaceShell";
import { ProjectWorkspace } from "./ProjectWorkspace";

export function AccountProjectWorkspace(props: AccountSettingsFrameProps) {
  const { userId } = props;
  const { project, pending } = useAccountWorkspaceProject(
    userId,
    !props.disabled && !props.hideNavigation,
  );
  if (props.hideNavigation) {
    return (
      <WorkspaceShell title="Account" onNavigate={props.onNavigate}>
        {props.children}
      </WorkspaceShell>
    );
  }

  return (
    <ProjectWorkspace
      projectId={project?.id}
      name={project?.name}
      section="Account settings"
      accountStandalone={!props.disabled && (!userId || !pending) && !project}
      viewer={props.name}
      onNavigate={props.onNavigate}
    >
      {props.children}
    </ProjectWorkspace>
  );
}
