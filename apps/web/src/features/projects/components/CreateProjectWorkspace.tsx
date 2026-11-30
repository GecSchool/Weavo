import { useProjectList } from "../model/useProjectList";
import type { ReactNode } from "react";
import { useUnsavedChanges } from "@/shared/model/useUnsavedChanges";
import { useProjectCreation } from "../model/useProjectCreation";
import { CreateProjectLayout } from "./CreateProjectLayout";
import { CreateProjectForm } from "./CreateProjectForm";
export function CreateProjectWorkspace({
  userId,
  name,
  intro,
}: {
  userId: string;
  name: string;
  intro: ReactNode;
}) {
  const form = useProjectCreation(userId);
  const unsaved = useUnsavedChanges(form.dirty);
  const projects = useProjectList(false);
  const hasProjects = projects.data?.some((item) => item.kind === "available");
  return (
    <CreateProjectLayout
      name={name}
      hasProjects={hasProjects}
      onNavigate={unsaved.onNavigate}
      intro={form.attempt ? undefined : intro}
    >
      <CreateProjectForm form={form} />
    </CreateProjectLayout>
  );
}
