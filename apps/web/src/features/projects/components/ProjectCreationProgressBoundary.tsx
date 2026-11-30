"use client";

import { usePathname } from "next/navigation";
import { useCallback, useState, type ReactNode } from "react";
import {
  ProjectCreationProgressProvider,
  type ProjectCreationProgress,
} from "../model/projectCreationProgressContext";
import { CreateProjectProgress } from "./CreateProjectProgress";

export function ProjectCreationProgressBoundary({
  children,
}: {
  children: ReactNode;
}) {
  const pathname = usePathname();
  const [dialog, setDialog] = useState<{
    progress: ProjectCreationProgress;
    open: boolean;
  }>();
  const showProgress = useCallback(
    (progress: ProjectCreationProgress | null) => {
      setDialog((current) => {
        if (progress) return { progress, open: true };
        return current?.open ? { ...current, open: false } : current;
      });
    },
    [],
  );

  return (
    <ProjectCreationProgressProvider value={showProgress}>
      {children}
      {dialog && (
        <CreateProjectProgress
          progress={dialog.progress}
          open={dialog.open && pathname === "/projects/new"}
          onClose={() => showProgress(null)}
        />
      )}
    </ProjectCreationProgressProvider>
  );
}
