import { isHttpStatus } from "@/shared/model/apiFailure";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import {
  projectDetailKey,
  projectsKey,
} from "@/features/projects/model/projectQueries";
import { ApiError } from "@/shared/types/ApiError";
import type {
  AnalysisDraftService,
  CandidateChanges,
  SourceChange,
} from "../types/analysis";
import type { useProjectDetails } from "@/features/projects/model/useProjectDetails";
import type { useDraftJobs } from "./useDraftJobs";
import type { useDraftReceipt } from "./useDraftReceipt";
import { candidateIssues, previousChangePending } from "./analysisFeedback";

export function useDraftMutations({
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
}: {
  service: AnalysisDraftService;
  projectId: string;
  analysisId: string;
  project: Pick<ReturnType<typeof useProjectDetails>, "refetch">;
  update: ReturnType<typeof useDraftReceipt>["update"];
  reloadAnalysis: ReturnType<typeof useDraftJobs>["reloadAnalysis"];
  requireRevision: ReturnType<typeof useDraftJobs>["requireRevision"];
  trackJob: ReturnType<typeof useDraftJobs>["trackJob"];
  setNotice: (value: string) => void;
  setCanceled: (value: boolean) => void;
}) {
  const queryClient = useQueryClient();

  function refreshConflict(error: unknown, revision: number) {
    if (error instanceof ApiError && error.code === "REVISION_CONFLICT") {
      const reported = error.details?.current_revision;
      requireRevision(
        typeof reported === "number" && Number.isSafeInteger(reported)
          ? Math.max(revision + 1, reported)
          : revision + 1,
      );
    }
    reloadAnalysis();
  }

  function refreshProject() {
    void queryClient.invalidateQueries({ queryKey: projectsKey, exact: true });
    void queryClient.invalidateQueries({
      queryKey: projectDetailKey(projectId),
      exact: true,
    });
  }

  const save = useMutation({
    mutationFn: ({
      revision,
      changes,
    }: {
      revision: number;
      changes: CandidateChanges;
    }) => service.save(revision, changes),
    onSuccess: ({ revision, validation }) => {
      requireRevision(revision);
      setNotice(
        validation === "PENDING"
          ? "Draft saved. Rechecking the affected sources…"
          : "Draft saved.",
      );
      reloadAnalysis();
    },
    onError: (error, { revision }) => {
      setNotice(
        isHttpStatus(error, 409)
          ? "The draft changed. Review the latest revision before saving again."
          : candidateIssues(error).length
            ? "Review the settings rejected by validation."
            : "The draft could not be saved.",
      );
      refreshConflict(error, revision);
    },
  });
  const changeSource = useMutation({
    mutationFn: ({
      revision,
      change,
    }: {
      revision: number;
      change: SourceChange;
    }) => service.changeSource(revision, change),
    onSuccess: (receipt) => {
      if (receipt.kind === "add") {
        trackJob(receipt.sourceId, receipt.jobId, {
          addition: receipt.revision,
        });
        setNotice("Source added to the draft. Waiting for analysis.");
      } else {
        update((previous) => ({
          ...previous,
          minRevision: Math.max(previous.minRevision, receipt.revision),
          removals: [...new Set([...previous.removals, receipt.sourceId])],
        }));
        setNotice(
          "Source removal added to the draft. Published data is unchanged.",
        );
      }
      reloadAnalysis();
      refreshProject();
    },
    onError: (error, { revision }) => {
      if (error instanceof ApiError && error.code === "REVISION_CONFLICT") {
        refreshConflict(error, revision);
        setNotice(
          "The draft changed. Review the latest revision and submit the source change again.",
        );
      } else {
        setNotice(
          "The source change could not be confirmed. Check the draft before trying again.",
        );
        reloadAnalysis();
      }
      refreshProject();
    },
  });
  const retry = useMutation({
    mutationFn: ({ sourceId }: { sourceId: string; revision: number }) =>
      service.retry(sourceId),
    onSuccess: (jobId, { sourceId, revision }) => {
      trackJob(sourceId, jobId, { retry: revision });
      setNotice("Source retry received.");
    },
    onError: () => setNotice("The source retry could not be requested."),
  });
  const approve = useMutation({
    mutationFn: async (revision: number) => {
      const { data: current } = await project.refetch({ throwOnError: true });
      if (current?.currentAnalysisId !== analysisId) {
        throw new Error("This analysis is no longer the current draft.");
      }
      return service.approve(revision);
    },
    onSuccess: (jobId) => {
      update((previous) => ({ ...previous, approvalJobId: jobId }));
      refreshProject();
    },
    onError: (error, revision) => {
      setNotice(
        error instanceof ApiError && error.code === "PREVIOUS_CHANGE_PENDING"
          ? previousChangePending
          : error instanceof ApiError && error.code === "REVISION_CONFLICT"
            ? "The draft changed before approval. Review the latest revision."
            : isHttpStatus(error, 422)
              ? "Approval requirements were not met. Check validation and removal impact."
              : "The approval could not be confirmed. Check the draft and validation status.",
      );
      refreshConflict(error, revision);
      refreshProject();
    },
  });
  const cancel = useMutation({
    mutationFn: (revision: number) => service.cancel(revision),
    onSuccess: () => {
      setCanceled(true);
      refreshProject();
    },
    onError: (error, revision) => {
      setNotice("The draft could not be canceled. Check its current revision.");
      refreshConflict(error, revision);
    },
  });

  return { save, changeSource, retry, approve, cancel };
}
