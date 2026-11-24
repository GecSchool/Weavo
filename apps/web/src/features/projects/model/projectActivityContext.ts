import { createContext, useContext } from "react";
import type { useProjectDashboard } from "./useProjectDashboard";

type ProjectActivityContextValue = ReturnType<typeof useProjectDashboard> & {
  checkingAccount: boolean;
};

export const ProjectActivityContext =
  createContext<ProjectActivityContextValue | null>(null);

export function useProjectActivityContext() {
  const activity = useContext(ProjectActivityContext);
  if (!activity) throw new Error("A project panel requires ProjectActivity.");
  return activity;
}
