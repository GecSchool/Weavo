import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import {
  isCanceledRequest,
  isRejectedRequest,
} from "@/shared/model/apiFailure";
import type { ProjectDetails, ProjectListItem } from "../types/projectApi";
import {
  projectDetailKey,
  projectScopeKey,
  projectsKey,
} from "./projectQueries";
import { useProjectService } from "./projectServices";

type DeletionResult =
  | { kind: "accepted" }
  | { kind: "checked"; projects: ProjectListItem[]; available: boolean }
  | { kind: "unconfirmed" };

export function useRemoveProject(projectId: string) {
  const service = useProjectService();
  const router = useRouter();
  const cache = useQueryClient();
  const key = projectDetailKey(projectId);
  const remove = useMutation({
    mutationFn: async (action: "delete" | "check"): Promise<DeletionResult> => {
      if (action === "delete") {
        try {
          await service.remove(projectId);
          return { kind: "accepted" };
        } catch (error) {
          if (isCanceledRequest(error) || isRejectedRequest(error)) throw error;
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
        const current = cache.getQueryData<ProjectDetails>(key);
        if (current) {
          const item: ProjectListItem = {
            kind: "blocked",
            id: current.id,
            name: current.name,
            status: "DELETING",
          };
          cache.setQueryData<ProjectListItem[]>(projectsKey, (items) =>
            items?.map((entry) => (entry.id === projectId ? item : entry)),
          );
        }
      }
      cache.removeQueries({ queryKey: projectScopeKey(projectId) });
      void cache.invalidateQueries({ queryKey: projectsKey, exact: true });
      router.replace("/projects");
    },
  });
  return remove;
}
