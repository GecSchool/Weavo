"use client";

import { useQuery } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { useEffect, useRef, useState } from "react";
import type { ProjectService } from "../types/projectApi";
import type { ProjectCreationProgress } from "./projectCreationProgressContext";
import { analysisHref, dashboardHref } from "./projectLinks";
import { initialAnalysisStatusOptions } from "./projectQueries";

type AcceptedAnalysis = Pick<
  ProjectCreationProgress,
  "name" | "sourceCount"
> & {
  projectId: string;
  analysisId: string;
};

export function useInitialAnalysisProgress(
  service: Pick<ProjectService, "getAnalysisStatus">,
  showProgress: (progress: ProjectCreationProgress | null) => void,
) {
  const { push } = useRouter();
  const [accepted, setAccepted] = useState<AcceptedAnalysis>();
  const leaving = useRef(false);
  const { data, isError, isFetching, refetch } = useQuery(
    initialAnalysisStatusOptions(service, accepted),
  );

  useEffect(() => {
    if (!accepted || leaving.current) return;
    const { projectId, analysisId, name, sourceCount } = accepted;

    if (!isError && data && data !== "RUNNING") {
      leaving.current = true;
      push(analysisHref(projectId, analysisId));
      return;
    }

    const statusUnavailable = isError && !isFetching;
    showProgress({
      name,
      sourceCount,
      phase: statusUnavailable ? "status-error" : "running",
      leave: () => {
        leaving.current = true;
        push(dashboardHref(projectId));
      },
      retryStatus: statusUnavailable ? () => void refetch() : undefined,
    });
  }, [accepted, data, isError, isFetching, refetch, push, showProgress]);

  return setAccepted;
}
