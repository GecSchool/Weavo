"use client";

import Link from "next/link";
import { ProjectWorkspace } from "@/features/projects/components/ProjectWorkspace";
import { Button, buttonClasses } from "@/shared/components/ui/Button";
import { muted, titleClass, outlineLink } from "./reviewStyles";

import { AnalysisStatusFrame } from "./AnalysisStatusFrame";
import { AnalysisStatusPending } from "./AnalysisStatusPending";
import { AnalysisReviewPending } from "./AnalysisReviewPending";
import type { useAnalysisReviewFlow } from "../model/useAnalysisReviewFlow";

export function AnalysisReviewStatus({
  projectId,
  viewerName,
  name,
  projectUrl,
  currentDraft,
  currentJob,
  sourceKeys,
  status,
  draftClosed,
  notReady,
  approval,
  canceled,
  draftFailed,
  analysisFetched,
  reloadAnalysis,
}: ReturnType<typeof useAnalysisReviewFlow>["status"]) {
  if (approval || canceled) {
    return (
      <ProjectWorkspace
        projectId={projectId}
        name={name}
        section="Collection settings"
        viewer={viewerName}
      >
        <div className="grid justify-items-start gap-4">
          <h1 className={titleClass}>
            {approval ? "Approval received" : "Draft canceled"}
          </h1>
          <p className={muted} role="status">
            {approval
              ? "Your request was accepted. You can follow collection and ingestion in the project dashboard."
              : "The draft was canceled before approval."}
          </p>
          <Link
            href={
              approval
                ? `${projectUrl}?job=${encodeURIComponent(approval)}`
                : projectUrl
            }
            className={buttonClasses({ className: "no-underline" })}
          >
            Open project dashboard
          </Link>
        </div>
      </ProjectWorkspace>
    );
  }

  if (draftClosed) {
    return (
      <ProjectWorkspace
        projectId={projectId}
        name={name}
        section="Collection settings"
        viewer={viewerName}
      >
        <div className="grid justify-items-start gap-4">
          <h1 className={titleClass}>Draft editing closed</h1>
          <p className={muted}>
            Check the project for its latest draft or task.
          </p>
          {currentDraft ? (
            <Link
              href={`${projectUrl}/analyses/${encodeURIComponent(currentDraft)}`}
              className={outlineLink}
            >
              Open current draft
            </Link>
          ) : (
            <Link
              href={
                currentJob
                  ? `${projectUrl}?job=${encodeURIComponent(currentJob)}`
                  : projectUrl
              }
              className={outlineLink}
            >
              {currentJob ? "View current task" : "Open project dashboard"}
            </Link>
          )}
        </div>
      </ProjectWorkspace>
    );
  }

  if (!notReady) return null;

  if (!draftFailed && status !== "CANCELLED") {
    if (!status || !analysisFetched) {
      return (
        <AnalysisReviewPending
          projectId={projectId}
          name={name}
          viewer={viewerName}
          sourceKeys={sourceKeys}
        />
      );
    }
    const count = sourceKeys?.length;
    return (
      <AnalysisStatusPending
        context={
          sourceKeys
            ? `${name} · ${count} ${count === 1 ? "source" : "sources"}`
            : undefined
        }
        viewer={viewerName}
        dashboard={projectUrl}
      />
    );
  }

  return (
    <AnalysisStatusFrame viewer={viewerName} dashboard={projectUrl}>
      {draftFailed ? (
        <div className="grid justify-items-start gap-3">
          <h1 className={titleClass}>Analysis unavailable</h1>
          <p className={muted} role="alert">
            We couldn’t load the current analysis or its samples.
          </p>
          <Button variant="outline" onClick={reloadAnalysis}>
            Try again
          </Button>
        </div>
      ) : (
        <div className="grid gap-3">
          <h1 className={titleClass}>Draft canceled</h1>
          <Link href={projectUrl} className={outlineLink}>
            Open project dashboard
          </Link>
        </div>
      )}
    </AnalysisStatusFrame>
  );
}
