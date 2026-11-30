import { captureScreenLocation } from "./screenLocation";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import {
  isCanceledRequest,
  isRejectedRequest,
} from "@/shared/model/apiFailure";
import { ApiError } from "@/shared/types/ApiError";
import type { ProjectDetails } from "../types/projectApi";
import { analysisHref } from "./projectLinks";
import {
  projectDetailKey,
  projectScopeKey,
  projectsKey,
} from "./projectQueries";
import { useProjectService } from "./projectServices";

export type DraftStartResult =
  | { kind: "ready"; analysisId: string }
  | { kind: "missing" }
  | { kind: "unconfirmed" };

export function useOpenProjectDraft(projectId: string, collection: boolean) {
  const service = useProjectService();
  const router = useRouter();
  const cache = useQueryClient();
  const key = projectDetailKey(projectId);
  async function checkDraft(): Promise<DraftStartResult> {
    let current: ProjectDetails;
    try {
      current = await service.get(projectId);
    } catch (error) {
      if (isCanceledRequest(error)) throw error;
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
          isCanceledRequest(error) ||
          (isRejectedRequest(error) &&
            !(
              error instanceof ApiError && error.code === "ANALYSIS_IN_PROGRESS"
            ))
        )
          throw error;
        return checkDraft();
      }
    },
    onSuccess: (result) => {
      if (result.kind !== "ready") return;
      void cache.invalidateQueries({ queryKey: projectsKey, exact: true });
      void cache.invalidateQueries({ queryKey: projectScopeKey(projectId) });
    },
  });
  const checkingDraft = draft.isPending && draft.variables?.action === "check";
  const draftAction: "check" | "start" =
    checkingDraft || draft.data?.kind === "unconfirmed" ? "check" : "start";
  function openDraft(input: { action: "start" | "check"; sourceId?: string }) {
    const isCurrentScreen = captureScreenLocation();
    draft.mutate(input, {
      onSuccess: (result) => {
        if (result.kind !== "ready" || !isCurrentScreen()) return;
        const url = analysisHref(projectId, result.analysisId);
        const query =
          input.sourceId && new URLSearchParams({ source: input.sourceId });
        router.push(query ? `${url}?${query}` : url);
      },
    });
  }
  return { draft: { ...draft, mutate: openDraft }, checkingDraft, draftAction };
}
