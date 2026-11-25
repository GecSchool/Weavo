"use client";

import Link from "next/link";
import { ProjectsHeader } from "@/features/projects/components/ProjectsHeader";
import { ProjectWorkspace } from "@/features/projects/components/ProjectWorkspace";
import { Button, buttonClasses } from "@/shared/components/ui/Button";
import { Icon } from "@/shared/components/ui/Icon";
import { LoadingPlaceholder } from "@/shared/components/LoadingPlaceholder";
import { Skeleton } from "@/shared/components/ui/Skeleton";
import { Spinner } from "@/shared/components/ui/Spinner";
import { heading, muted, titleClass, outlineLink } from "./reviewStyles";

import { useAnalysisReviewContext } from "../model/analysisReviewContext";

export function AnalysisReviewStatus() {
  const {
    review,
    projectId,
    viewerName,
    name,
    projectUrl,
    project,
    snapshot,
    draftClosed,
    notReady,
  } = useAnalysisReviewContext();
  if (review.approval || review.canceled) {
    return (
      <ProjectWorkspace
        projectId={projectId}
        name={name}
        section="Collection settings"
        viewer={viewerName}
      >
        <div className="grid justify-items-start gap-4">
          <h1 className={titleClass}>
            {review.approval ? "Approval received" : "Draft canceled"}
          </h1>
          <p className={muted} role="status">
            {review.approval
              ? "Your request was accepted. You can follow collection and ingestion in the project dashboard."
              : "The draft was canceled before approval."}
          </p>
          <Link
            href={
              review.approval
                ? `${projectUrl}?job=${encodeURIComponent(review.approval)}`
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

  if (draftClosed && project) {
    const currentDraft = project.currentAnalysisId;
    const currentJob = project.currentJobId;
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

  if (notReady) {
    return (
      <>
        <ProjectsHeader name={viewerName} />
        <main className="mx-auto grid w-full max-w-project-create gap-8 px-6 py-8 font-ui text-foreground lg:px-0 lg:py-auth-back">
          <Link
            href="/projects"
            className="flex w-fit items-center gap-2 text-body-sm text-foreground no-underline hover:underline"
          >
            <Icon name="back" size="sm" /> All projects
          </Link>
          {review.draftFailed ? (
            <div className="grid justify-items-start gap-3">
              <h1 className={titleClass}>Analysis unavailable</h1>
              <p className={muted} role="alert">
                We couldn’t load the current analysis or its samples.
              </p>
              <Button variant="outline" onClick={review.reloadAnalysis}>
                Try again
              </Button>
            </div>
          ) : snapshot?.status === "CANCELLED" ? (
            <div className="grid gap-3">
              <h1 className={titleClass}>Draft canceled</h1>
              <Link href={projectUrl} className={outlineLink}>
                Open project dashboard
              </Link>
            </div>
          ) : (
            <div className="grid gap-4">
              <h1 className={titleClass}>
                {snapshot ? "Analysis in progress" : "Loading analysis…"}
              </h1>
              {snapshot ? (
                <>
                  <p className={muted}>
                    We’re checking your sources and suggesting common fields.
                  </p>
                  <p className="m-0 text-body-xs text-muted-foreground">
                    You can leave this page and return from your project list.
                  </p>
                  <div className="mt-6 grid gap-3">
                    <p className="m-0 text-body-xs text-muted-foreground">
                      PROJECT
                    </p>
                    <h2 className={heading}>{name}</h2>
                    <div
                      className="flex items-center gap-2 text-body-xs text-muted-foreground"
                      role="status"
                    >
                      <Spinner decorative size="sm" /> Analysis started
                    </div>
                  </div>
                  <p className="m-0 text-body-xs text-muted-foreground">
                    Source results are available after analysis finishes.
                  </p>
                </>
              ) : (
                <LoadingPlaceholder label="Loading analysis status…">
                  <div className="grid gap-4">
                    <Skeleton className="h-4 w-3/4" />
                    <Skeleton className="h-4 w-1/2" />
                  </div>
                </LoadingPlaceholder>
              )}
            </div>
          )}
        </main>
      </>
    );
  }

  return null;
}
