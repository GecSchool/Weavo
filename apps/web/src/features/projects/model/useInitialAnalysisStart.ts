"use client";

import { useRouter } from "next/navigation";
import { useStartInitialAnalysis } from "./useStartInitialAnalysis";
import { analysisHref } from "./projectLinks";
import type { ProjectService } from "../types/projectApi";

export function useInitialAnalysisStart(
  service: ProjectService,
  userId?: string,
) {
  const router = useRouter();
  const start = useStartInitialAnalysis(service, userId);
  return {
    start,
    startAndNavigate: (projectId: string) =>
      start.mutate(projectId, {
        onSuccess: (id) => router.push(analysisHref(projectId, id)),
      }),
  };
}
