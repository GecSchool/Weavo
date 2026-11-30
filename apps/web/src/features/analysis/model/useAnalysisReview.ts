"use client";

import { useProjectService } from "@/features/projects/model/projectServices";
import { activeSchemaOptions } from "@/features/projects/model/projectQueries";
import { useDraftJobs } from "./useDraftJobs";
import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { useProjectDetails } from "@/features/projects/model/useProjectDetails";
import {
  analysisDraftOptions,
  publishedSamplesOptions,
} from "./analysisQueries";
import { useAnalysisServices } from "./analysisServices";
import { candidateIssues } from "./analysisFeedback";
import { useDraftMutations } from "./useDraftMutations";
import { useDraftReceipt } from "./useDraftReceipt";

export const reviewSteps = [
  "Sources",
  "Common fields",
  "Collection rules",
  "Samples",
  "Review & approve",
] as const;

export function usePublishedSamples(
  projectId: string,
  version: number | undefined,
  open: boolean,
) {
  const services = useAnalysisServices();
  return useQuery(publishedSamplesOptions(services, projectId, version, open));
}

export function useAnalysisReview(
  projectId: string,
  analysisId: string,
  userId?: string,
) {
  const services = useAnalysisServices();
  const service = services.draft(projectId, analysisId);
  const draftOptions = analysisDraftOptions(service, projectId, analysisId);

  const [progress, setProgress] = useState({ step: 0, furthestStep: 0 });

  function setStep(step: number, freeNavigation: boolean) {
    setProgress((current) => {
      if (
        step === current.step ||
        step < 0 ||
        step >= reviewSteps.length ||
        (!freeNavigation && step > current.furthestStep + 1)
      )
        return current;
      return { step, furthestStep: Math.max(current.furthestStep, step) };
    });
  }
  const draftReceipt = useDraftReceipt(userId, projectId, analysisId);
  const { receipt, update, ready: receiptReady } = draftReceipt;
  const {
    approvalJobId: approval,
    sourceJobs,
    addedSourceIds,
    removals: requestedRemovals,
  } = receipt;
  const [canceled, setCanceled] = useState(false);
  const [notice, setNotice] = useState("");

  const analysis = useQuery({
    ...draftOptions,
    refetchOnMount: "always",
    refetchInterval: ({ state }) =>
      !approval &&
      !canceled &&
      state.status !== "error" &&
      (state.data?.status === "RUNNING" ||
        state.data?.validation_status === "PENDING" ||
        !!state.data?.approval_block ||
        receipt.minRevision > (state.data?.candidate_revision ?? 0))
        ? 1_500
        : false,
  });
  const project = useProjectDetails(projectId);
  const projectService = useProjectService();
  const schema = useQuery({
    ...activeSchemaOptions(projectService, projectId),
    enabled: analysis.data?.status === "READY" && !!project.data,
  });
  const {
    retries,
    reloadAnalysis,
    requireRevision,
    trackJob,
    revisionIsCurrent,
  } = useDraftJobs(service, projectId, analysis, draftReceipt);

  const { save, changeSource, retry, approve, cancel } = useDraftMutations({
    service,
    projectId,
    analysisId,
    project,
    update,
    reloadAnalysis,
    requireRevision,
    trackJob,
    setNotice,
    setCanceled,
  });

  return {
    project,
    schema,
    analysis,
    reloadAnalysis,
    receiptReady,
    step: progress.step,
    furthestStep: progress.furthestStep,
    setStep,
    notice,
    setNotice,
    approval,
    canceled,
    retries,
    save,
    issues: candidateIssues(save.error),
    changeSource,
    addedSourceIds,
    requestedRemovals,
    retry,
    approve,
    cancel,
    busy:
      save.isPending ||
      changeSource.isPending ||
      retry.isPending ||
      approve.isPending ||
      cancel.isPending,
    retryRunning: sourceJobs.length > 0,
    draftCurrent: revisionIsCurrent,
    hasError:
      save.isError ||
      changeSource.isError ||
      retry.isError ||
      approve.isError ||
      cancel.isError,
  };
}
