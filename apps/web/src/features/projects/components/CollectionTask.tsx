"use client";

import { LoadingTable } from "@/shared/components/LoadingTable";
import { RetryNotice } from "@/shared/components/RetryNotice";
import {
  pageTitle,
  divider,
  muted,
  sectionTitle,
  workspaceTitle,
} from "@/shared/components/workspaceStyles";
import Link from "next/link";
import {
  collectionResultStatus,
  collectionTaskProgress,
  issueExplanation,
  issueTitle,
  jobFinished,
  sourceResultStatus,
} from "../model/collectionStatus";
import { useProjectActivityContext } from "../model/projectActivityContext";
import { dashboardHref } from "../model/useProjectDashboard";
import { linkStyle, textLink } from "./collectionStyles";
import { ChangeApplicationStatus } from "./ChangeApplicationStatus";
import { StatusText } from "./StatusText";

export function CollectionTask() {
  const taskPanel = useProjectActivityContext("taskPanel");
  if (!taskPanel) return null;
  const { projectId, job, sources, failed, retry } = taskPanel;
  const { finished, waiting } = collectionTaskProgress(job);
  const heading = job?.changeResult
    ? "Change application"
    : finished
      ? "Collection results"
      : waiting
        ? "Collection requested"
        : "Task progress";
  return (
    <div className="grid gap-8">
      <div className="grid gap-2">
        <p className={muted}>Dashboard / Collection task</p>
        <h1 className={job?.changeResult ? workspaceTitle : pageTitle}>
          {failed ? "Task unavailable" : heading}
        </h1>
        {!failed && (
          <p className={muted}>
            {job?.changeResult
              ? "Track the change and the API version currently available."
              : waiting
                ? "The project collection request has been received."
                : "Review the latest source-level outcome."}
          </p>
        )}
      </div>
      {failed ? (
        <RetryNotice
          text="We couldn’t load this task for your project."
          retry={retry}
        />
      ) : job ? (
        <>
          {job.changeResult ? (
            <ChangeApplicationStatus
              projectId={projectId}
              change={job.changeResult}
            />
          ) : (
            <section className="grid gap-3" aria-label="Task status">
              <h2 className={sectionTitle}>Task status</h2>
              <StatusText status={collectionResultStatus(job)} />
              {!jobFinished(job) && (
                <p className={muted}>
                  Collection and processing may still be in progress. Each
                  source result includes any required ingestion.
                </p>
              )}
              <p className="m-0 text-body-xs text-muted-foreground">
                Manual requests do not change the regular source schedule.
              </p>
            </section>
          )}
          <section className="grid gap-3" aria-label="Source results">
            <h2 className={sectionTitle}>Source results</h2>
            <p className={muted}>Results appear as each source finishes.</p>
            {job.sources.length === 0 && (
              <p className={muted}>Source results have not been reported.</p>
            )}
            {job.sources.map((result) => {
              const source = sources.find(({ id }) => id === result.id);
              return (
                <div
                  key={result.id}
                  className={`${divider} grid gap-3 py-4 sm:grid-cols-[minmax(0,1fr)_auto]`}
                >
                  <div className="grid gap-1">
                    <p className="m-0 break-all text-body-sm font-medium">
                      {source?.listUrl ?? result.id}
                    </p>
                    {result.issue && (
                      <p className={muted}>
                        {issueExplanation(result.issue) ??
                          issueTitle(result.issue)}
                      </p>
                    )}
                    {(result.listItemCount !== null ||
                      result.normalExtractedRecordCount !== null) && (
                      <p className={muted}>
                        List items {result.listItemCount ?? "—"} · Successful
                        extractions {result.normalExtractedRecordCount ?? "—"}
                      </p>
                    )}
                  </div>
                  <div className="grid justify-items-start gap-2 sm:justify-items-end">
                    <StatusText status={sourceResultStatus(result)} size="sm" />
                    {source && result.issue && (
                      <Link
                        className={textLink}
                        href={dashboardHref(projectId, { sourceId: source.id })}
                      >
                        Review source
                      </Link>
                    )}
                  </div>
                </div>
              );
            })}
          </section>
        </>
      ) : (
        <LoadingTable label="Loading task…" columns={2} />
      )}
      <Link href={dashboardHref(projectId)} className={linkStyle}>
        Back to dashboard
      </Link>
    </div>
  );
}
