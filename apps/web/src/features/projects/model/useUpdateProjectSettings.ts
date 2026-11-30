import { isCurrentSessionGeneration } from "@/features/auth/model/sessionGeneration";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useAuthRuntime } from "@/features/auth/model/AuthProvider";
import type {
  ProjectDetails,
  ProjectListItem,
  ProjectSettingsChange,
} from "../types/projectApi";
import { projectDetailKey, projectsKey } from "./projectQueries";
import { useProjectService } from "./projectServices";

export function useUpdateProjectSettings(projectId: string) {
  const service = useProjectService();
  const { session } = useAuthRuntime();
  const cache = useQueryClient();
  const detailKey = projectDetailKey(projectId);
  return useMutation({
    mutationFn: (changes: ProjectSettingsChange) =>
      service.update(projectId, changes),
    onMutate: async ({ name }) => {
      const generation = session.ticket()?.generation;
      if (name === undefined) return { generation };
      await Promise.all([
        cache.cancelQueries({ queryKey: detailKey, exact: true }),
        cache.cancelQueries({ queryKey: projectsKey, exact: true }),
      ]);
      if (!isCurrentSessionGeneration(session, generation)) return;
      const detailName = cache.getQueryData<ProjectDetails>(detailKey)?.name;
      const listName = cache
        .getQueryData<ProjectListItem[]>(projectsKey)
        ?.find((item) => item.id === projectId)?.name;
      cache.setQueryData<ProjectDetails>(
        detailKey,
        (project) => project && { ...project, name },
      );
      cache.setQueryData<ProjectListItem[]>(projectsKey, (projects) =>
        projects?.map((project) =>
          project.id === projectId ? { ...project, name } : project,
        ),
      );
      return { generation, detailName, listName };
    },
    onError: (_error, { name }, context) => {
      if (!context || !isCurrentSessionGeneration(session, context.generation))
        return;
      const { detailName, listName } = context;
      if (name !== undefined && detailName !== undefined) {
        cache.setQueryData<ProjectDetails>(detailKey, (project) =>
          project?.name === name ? { ...project, name: detailName } : project,
        );
      }
      if (name !== undefined && listName !== undefined) {
        cache.setQueryData<ProjectListItem[]>(projectsKey, (projects) =>
          projects?.map((item) =>
            item.id === projectId && item.name === name
              ? { ...item, name: listName }
              : item,
          ),
        );
      }
      void cache.invalidateQueries({ queryKey: detailKey, exact: true });
      void cache.invalidateQueries({ queryKey: projectsKey, exact: true });
    },
    onSuccess: (project, { name }, context) => {
      if (!context || !isCurrentSessionGeneration(session, context.generation))
        return;
      cache.setQueryData(detailKey, project);
      if (name !== undefined) {
        cache.setQueryData<ProjectListItem[]>(projectsKey, (projects) =>
          projects?.map((item) =>
            item.id === projectId ? { ...item, name: project.name } : item,
          ),
        );
      }
      void cache.invalidateQueries({ queryKey: projectsKey, exact: true });
    },
  });
}
