"use client";

import { OperationProgressBar } from "@/shared/components/ui/OperationProgressBar";
import { RetryNotice } from "@/shared/components/RetryNotice";
import {
  pageTitle,
  muted,
  sectionTitle,
  workspaceTitle,
} from "@/shared/components/workspaceStyles";
import Link from "next/link";
import {
  collectionResultStatus,
  collectionTaskProgress,
  jobFinished,
  sourceResultStatus,
} from "../model/collectionJobLifecycle";
import { issueExplanation, issueTitle } from "../model/sourceCollectionState";
import { useProjectActivityContext } from "../model/projectActivityContext";
import { dashboardHref } from "../model/projectLinks";
import { BackToDashboard } from "./BackToDashboard";
import { textLink } from "./collectionStyles";
import { ChangeApplicationStatus } from "./ChangeApplicationStatus";
import { StatusText } from "./StatusText";
import { CollectionTaskPending } from "./CollectionTaskPending";
import { CollectionSourceResultRow } from "./CollectionSourceResultRow";

export function CollectionTask() {
  const taskPanel = useProjectActivityContext("taskPanel");
  if (!taskPanel) return null;
  const { projectId, job, sources, failed, retry } = taskPanel;
  const { finished, waiting } = collectionTaskProgress(job);
  if (!failed && !job) return <CollectionTaskPending projectId={projectId} />;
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
              hasSourceResults={job.sources.length > 0}
            />
          ) : (
            <section className="grid gap-3" aria-label="Task status">
              <h2 className={sectionTitle}>Task status</h2>
              <div role="status">
                <StatusText status={collectionResultStatus(job)} />
              </div>
              {!finished && <OperationProgressBar />}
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
          <section
            id="source-results"
            tabIndex={-1}
            className="grid gap-3"
            aria-label="Source results"
          >
            <h2 className={sectionTitle}>Source results</h2>
            <p className={muted}>
              {finished
                ? "Most recent available results for this project."
                : "Results appear as each source finishes."}
            </p>
            {job.sources.length === 0 && (
              <p className={muted}>Source results have not been reported.</p>
            )}
            {job.sources.map((result) => {
              const source = sources.find(({ id }) => id === result.id);
              return (
                <CollectionSourceResultRow
                  key={result.id}
                  detail={
                    <>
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
                    </>
                  }
                  status={
                    <>
                      <StatusText
                        status={sourceResultStatus(result)}
                        size="sm"
                      />
                      {source && result.issue && (
                        <Link
                          className={textLink}
                          href={dashboardHref(projectId, {
                            sourceId: source.id,
                          })}
                        >
                          Review source
                        </Link>
                      )}
                    </>
                  }
                />
              );
            })}
          </section>
        </>
      ) : null}
      <BackToDashboard projectId={projectId} appearance="button" />
    </div>
  );
}
