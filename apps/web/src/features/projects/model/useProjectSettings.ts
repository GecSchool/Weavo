"use client";

import { useProjectDetails } from "./useProjectDetails";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { useWebRuntime } from "@/features/auth/model/AuthProvider";
import { createCollectionService } from "../services/collectionService";
import { createProjectService } from "../services/projectService";
import type {
  ProjectDetails,
  ProjectListItem,
  ProjectSettingsChange,
} from "../types/projectApi";
import { analysisHref, projectsKey } from "./useProjects";
import { ApiError } from "@/shared/types/ApiError";

type DeletionResult =
  | { kind: "accepted" }
  | { kind: "checked"; projects: ProjectListItem[]; available: boolean }
  | { kind: "unconfirmed" };

export type DraftStartResult =
  | { kind: "ready"; analysisId: string }
  | { kind: "missing" }
  | { kind: "unconfirmed" };

function isCanceled(error: unknown) {
  return error instanceof ApiError && error.kind === "canceled";
}

function isDefiniteRejection(error: unknown) {
  return (
    error instanceof ApiError &&
    error.status !== undefined &&
    error.status >= 400 &&
    error.status < 500 &&
    error.status !== 408
  );
}

export function useProjectSettings(projectId: string, collection = false) {
  const { clients } = useWebRuntime();
  const service = createProjectService(clients.control);
  const collectionService = createCollectionService(clients.control);
  const router = useRouter();
  const cache = useQueryClient();
  const key = [...projectsKey, projectId, "detail"] as const;
  const project = useProjectDetails(projectId);
  const activeVersion = useQuery({
    queryKey: [...projectsKey, projectId, "active-version"],
    queryFn: ({ signal }) => collectionService.activeVersion(projectId, signal),
    enabled: collection && project.isSuccess,
  });
  const save = useMutation({
    mutationFn: (data: ProjectSettingsChange) =>
      service.update(projectId, data),
    onSuccess: (data) => {
      cache.setQueryData(key, data);
      void cache.invalidateQueries({ queryKey: projectsKey, exact: true });
    },
  });
  const remove = useMutation({
    mutationFn: async (action: "delete" | "check"): Promise<DeletionResult> => {
      if (action === "delete") {
        try {
          await service.remove(projectId);
          return { kind: "accepted" };
        } catch (error) {
          if (isCanceled(error) || isDefiniteRejection(error)) throw error;
        }
      }
      try {
        const projects = await service.list();
        const available = projects.some(
          (entry) => entry.id === projectId && entry.kind === "available",
        );
        return { kind: "checked", projects, available };
      } catch (error) {
        if (isCanceled(error)) throw error;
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
        const current = cache.getQueryData<typeof project.data>(key);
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
      cache.removeQueries({ queryKey: [...projectsKey, projectId] });
      void cache.invalidateQueries({ queryKey: projectsKey, exact: true });
      router.replace("/projects");
    },
  });
  async function checkDraft(): Promise<DraftStartResult> {
    let current: ProjectDetails;
    try {
      current = await service.get(projectId);
    } catch (error) {
      if (isCanceled(error)) throw error;
      return { kind: "unconfirmed" };
    }
    cache.setQueryData(key, current);
    return current.currentAnalysisId
      ? { kind: "ready", analysisId: current.currentAnalysisId }
      : { kind: "missing" };
  }

  const draft = useMutation({
    mutationFn: async ({
      action,
      sourceId,
    }: {
      action: "start" | "check";
      sourceId?: string;
    }): Promise<DraftStartResult> => {
      if (action === "check") return checkDraft();
      const current = await service.get(projectId);
      if (current.currentAnalysisId)
        return { kind: "ready", analysisId: current.currentAnalysisId };
      if (sourceId && !current.sources.some(({ id }) => id === sourceId)) {
        throw new Error("This source is unavailable in the current project.");
      }
      if (collection && !current.sources.length) {
        cache.setQueryData(key, current);
        throw new Error("This project has no connected sources.");
      }
      try {
        const { analysisId } = await service.beginAnalysis(
          projectId,
          collection ? current.sources.map(({ id }) => id) : [],
          collection ? "schema_revision" : "source_attachment",
        );
        return { kind: "ready", analysisId };
      } catch (error) {
        if (
          isCanceled(error) ||
          (isDefiniteRejection(error) &&
            !(
              error instanceof ApiError && error.code === "ANALYSIS_IN_PROGRESS"
            ))
        )
          throw error;
        return checkDraft();
      }
    },
    onSuccess: (result, { sourceId }) => {
      if (result.kind !== "ready") return;
      void cache.invalidateQueries({ queryKey: projectsKey });
      const url = analysisHref(projectId, result.analysisId);
      if (collection) {
        router.push(url);
        return;
      }
      const params = new URLSearchParams({ manage: "sources" });
      if (sourceId) params.set("source", sourceId);
      router.push(`${url}?${params}`);
    },
  });
  const checkingDraft = draft.isPending && draft.variables?.action === "check";
  const draftAction: "check" | "start" =
    checkingDraft || draft.data?.kind === "unconfirmed" ? "check" : "start";
  const canOpenDraft =
    !draft.isPending &&
    draft.data?.kind !== "ready" &&
    (draftAction === "check" ||
      (!!project.data?.sources.length &&
        activeVersion.isSuccess &&
        !!activeVersion.data));
  return {
    project,
    canOpenDraft,
    openDraft: () => {
      if (canOpenDraft) draft.mutate({ action: draftAction });
    },
    retryProject: () => void project.refetch(),
    retryActiveVersion: () => void activeVersion.refetch(),
    activeVersion,
    save,
    remove,
    draft,
    checkingDraft,
    draftAction,
  };
}
