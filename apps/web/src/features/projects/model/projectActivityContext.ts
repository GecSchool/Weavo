import { createContext, useContext } from "react";
import type { useProjectDashboard } from "./useProjectDashboard";

type ProjectActivityContextValue = ReturnType<typeof useProjectDashboard>;
type Panel = "overviewPanel" | "sourcePanel" | "taskPanel";

export const ProjectActivityContext =
  createContext<ProjectActivityContextValue | null>(null);

export function useProjectActivityContext<Key extends Panel>(panel: Key) {
  const activity = useContext(ProjectActivityContext);
  if (!activity) throw new Error("A project panel requires ProjectActivity.");
  return activity[panel];
}
