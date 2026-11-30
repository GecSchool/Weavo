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
import { useEffect } from "react";
