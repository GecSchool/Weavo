"use client";

import { useStartInitialAnalysis } from "./useStartInitialAnalysis";
import { useProjectService } from "./projectServices";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useRef, useState } from "react";
import {
  creationStorage,
  isConfirmedCreationFailure,
  isCreationRetryExpired,
  readCreationAttempt,
  writeCreationAttempt,
  type CreationAttempt,
} from "./projectCreation";
import { useInitialAnalysisProgress } from "./useInitialAnalysisProgress";
import { useProjectCreationProgress } from "./projectCreationProgressContext";
import { projectsKey } from "./projectQueries";

export function useProjectCreationRequest(userId: string) {
  const service = useProjectService();
  const queryClient = useQueryClient();
  const showProgress = useProjectCreationProgress();
  const waitForAnalysis = useInitialAnalysisProgress(service, showProgress);
  const [attempt, setAttempt] = useState(() =>
    readCreationAttempt(creationStorage(), userId),
  );
  const [message, setMessage] = useState("");
  const [pending, setPending] = useState(false);
  const busy = useRef(false);
  const create = useMutation({
    mutationFn: (current: CreationAttempt) =>
      current.projectId
        ? Promise.resolve({ projectId: current.projectId })
        : service.create(current.input, current.key),
    onSuccess: (_result, current) => {
      if (!current.projectId)
        void queryClient.invalidateQueries({
          queryKey: projectsKey,
          exact: true,
        });
    },
  });
  const analyze = useStartInitialAnalysis(service, userId);

  function remember(current: CreationAttempt | null) {
    writeCreationAttempt(creationStorage(), userId, current);
    setAttempt(current);
  }

  function showRequest(current: CreationAttempt) {
    writeCreationAttempt(creationStorage(), userId, current);
    showProgress({
      name: current.input.name,
      sourceCount: current.input.sourceUrls.length,
      phase: current.projectId ? "starting" : "creating",
    });
  }

  async function start(current: CreationAttempt) {
    if (busy.current) return;
    if (isCreationRetryExpired(current)) {
      setMessage(
        "The request is past the safe retry window. Check your project list before starting again.",
      );
      return;
    }
    busy.current = true;
    setPending(true);
    setMessage("");
    showRequest(current);
    let tracking = false;
    try {
      let projectId: string;
      try {
        ({ projectId } = await create.mutateAsync(current));
      } catch (error) {
        const rejected = isConfirmedCreationFailure(error);
        if (rejected) remember(null);
        else setAttempt(current);
        setMessage(
          rejected
            ? "Control could not create the project. Check the details and try again."
            : "We couldn’t confirm project creation. Retry to check the same request.",
        );
        return;
      }
      const created = { ...current, projectId };
      showRequest(created);
      try {
        const analysisId = await analyze.mutateAsync(projectId);
        waitForAnalysis({
          projectId,
          analysisId,
          name: created.input.name,
          sourceCount: created.input.sourceUrls.length,
        });
        tracking = true;
      } catch {
        setAttempt(created);
        setMessage(
          "Your project was created. You can start analysis again without creating another project.",
        );
      }
    } finally {
      if (!tracking) {
        busy.current = false;
        setPending(false);
        showProgress(null);
      }
    }
  }

  return {
    attempt,
    message,
    pending,
    canSubmit: () => !busy.current && !attempt,
    start,
    expired: attempt ? isCreationRetryExpired(attempt) : false,
    retry: () => {
      if (attempt) void start(attempt);
    },
    discardExpired: () => {
      if (attempt && isCreationRetryExpired(attempt)) {
        remember(null);
        setMessage("");
      }
    },
  };
}
