function storageKey(userId: string) {
  return `weavo:last-project:${userId}`;
}

export function readLastProject(userId: string) {
  try {
    return window.localStorage.getItem(storageKey(userId));
  } catch {
    return null;
  }
}

export function useRememberLastProject(userId?: string, projectId?: string) {
  useEffect(() => {
    if (!userId || !projectId) return;
    try {
      window.localStorage.setItem(storageKey(userId), projectId);
    } catch {
      // Project navigation remains available when storage is disabled.
    }
  }, [projectId, userId]);
}
import type { ProjectListItem } from "../types/projectApi";
import { useEffect } from "react";

export function chooseAvailableProject(
  projects: ProjectListItem[],
  last: string | null,
) {
  const available = projects.filter((project) => project.kind === "available");
  return available.find((project) => project.id === last) ?? available[0];
}
