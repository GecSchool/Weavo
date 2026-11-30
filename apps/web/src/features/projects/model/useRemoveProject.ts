import { captureScreenLocation } from "./screenLocation";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { isCanceledRequest, mayHaveApplied } from "@/shared/model/apiFailure";
import { workspaceHomeHref } from "@/shared/model/workspaceLinks";
import type { ProjectListItem } from "../types/projectApi";
import { projectScopeKey, projectsKey } from "./projectQueries";
import { useProjectService } from "./projectServices";

type DeletionResult =
  | { kind: "accepted" }
  | { kind: "checked"; projects: ProjectListItem[]; available: boolean }
  | { kind: "unconfirmed" };

export function useRemoveProject(projectId: string) {
  const service = useProjectService();
  const router = useRouter();
  const cache = useQueryClient();
  const remove = useMutation({
    mutationFn: async (action: "delete" | "check"): Promise<DeletionResult> => {
      if (action === "delete") {
        try {
          await service.remove(projectId);
          return { kind: "accepted" };
        } catch (error) {
          if (!mayHaveApplied(error)) throw error;
        }
      }
      try {
        const projects = await service.list();
        const available = projects.some(
          (entry) => entry.id === projectId && entry.kind === "available",
        );
        return { kind: "checked", projects, available };
      } catch (error) {
        if (isCanceledRequest(error)) throw error;
        return { kind: "unconfirmed" };
      }
    },
    onSuccess: async (result) => {
      if (result.kind === "unconfirmed") return;
      await cache.cancelQueries({ queryKey: projectsKey, exact: true });
      if (result.kind === "checked") {
        cache.setQueryData(projectsKey, result.projects);
        if (result.available) return;
      } else {
        cache.setQueryData<ProjectListItem[]>(projectsKey, (items) =>
          items?.map((entry) =>
            entry.id === projectId
              ? {
                  kind: "blocked",
                  id: entry.id,
                  name: entry.name,
                  status: "DELETING",
                }
              : entry,
          ),
        );
      }
      cache.removeQueries({ queryKey: projectScopeKey(projectId) });
      void cache.invalidateQueries({ queryKey: projectsKey, exact: true });
    },
  });
  return {
    ...remove,
    mutate(action: "delete" | "check") {
      const isCurrentScreen = captureScreenLocation();
      remove.mutate(action, {
        onSuccess: (result) => {
          if (
            isCurrentScreen() &&
            (result.kind === "accepted" ||
              (result.kind === "checked" && !result.available))
          )
            router.replace(workspaceHomeHref);
        },
      });
    },
  };
}
