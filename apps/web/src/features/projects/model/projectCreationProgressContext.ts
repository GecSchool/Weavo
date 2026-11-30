import { createServiceContext } from "@/shared/model/createServiceContext";

export type ProjectCreationProgress = {
  name: string;
  sourceCount: number;
  phase: "creating" | "starting" | "running" | "status-error";
  leave?: () => void;
  retryStatus?: () => void;
};

export const {
  Provider: ProjectCreationProgressProvider,
  useService: useProjectCreationProgress,
} = createServiceContext<(progress: ProjectCreationProgress | null) => void>(
  "ProjectCreationProgress",
);
