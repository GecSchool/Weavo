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
  return (
    <CreateProjectLayout
      name={name}
      onNavigate={unsaved.onNavigate}
      intro={form.attempt ? undefined : intro}
    >
      <CreateProjectForm form={form} />
    </CreateProjectLayout>
  );
}
