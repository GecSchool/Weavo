"use client";

import { useProjectApiKeyAccess } from "../model/useProjectApiKeys";
import { ProjectApiKeys } from "./ProjectApiKeys";

export function ProjectApiKeySection({ projectId }: { projectId: string }) {
  const { keys, visible, blocked } = useProjectApiKeyAccess(projectId);
  return (
    <ProjectApiKeys
      key={blocked ? "blocked" : "allowed"}
      projectId={projectId}
      visible={visible}
      blocked={blocked}
      keys={keys}
    />
  );
}
