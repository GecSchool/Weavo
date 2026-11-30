import { createContext, useContext } from "react";
import type { useProjectSettingsEditor } from "./useProjectSettingsEditor";

type ProjectSettingsContextValue = ReturnType<
  typeof useProjectSettingsEditor
>["sections"];
export const ProjectSettingsContext =
  createContext<ProjectSettingsContextValue | null>(null);

export function useProjectSettingsContext<
  Section extends keyof ProjectSettingsContextValue,
>(section: Section) {
  const editor = useContext(ProjectSettingsContext);
  if (!editor)
    throw new Error("A project settings section requires ProjectSettings.");
  return editor[section];
}
