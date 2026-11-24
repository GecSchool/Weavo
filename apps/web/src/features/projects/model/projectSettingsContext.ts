import { createContext, useContext } from "react";
import type { ProjectDetails } from "../types/projectApi";
import type { useProjectSettingsEditor } from "./useProjectSettingsEditor";

type ProjectSettingsContextValue = ReturnType<
  typeof useProjectSettingsEditor
> & { project: ProjectDetails };
export const ProjectSettingsContext =
  createContext<ProjectSettingsContextValue | null>(null);

export function useProjectSettingsContext() {
  const editor = useContext(ProjectSettingsContext);
  if (!editor)
    throw new Error("A project settings section requires ProjectSettings.");
  return editor;
}
