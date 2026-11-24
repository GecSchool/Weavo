"use client";

import { PageHeading } from "@/shared/components/PageHeading";
import { useProjectActivityContext } from "../model/projectActivityContext";
import {
  divider,
  muted,
  sectionTitle,
} from "@/shared/components/workspaceStyles";
import { readableDate } from "@/shared/model/readableDate";
import { LoadingNotice } from "@/shared/components/LoadingNotice";
import { RetryNotice } from "@/shared/components/RetryNotice";
import Link from "next/link";
import { Button } from "@/shared/components/ui/Button";
import {
  collectionResultStatus,
  issueTitle,
  statusLabel,
} from "../model/collectionStatus";
import { dashboardHref } from "../model/useProjectDashboard";
import { analysisHref } from "../model/useProjects";
import type { ProjectSource } from "../types/projectApi";
import { Metrics } from "./Metrics";
import { StatusText } from "./StatusText";
import { textLink } from "./collectionStyles";
import { UnconfirmedCollectionRequest } from "./UnconfirmedCollectionRequest";
function SourceRow({
  projectId,
  source,
  run,
  disabled,
}: {
  projectId: string;
  source: ProjectSource;
  run?: () => void;
  disabled: boolean;
}) {
  return (
    <li className={`${divider} grid gap-4 py-4`}>
      <div className="grid items-start gap-3 sm:grid-cols-[minmax(0,2fr)_minmax(0,1fr)_minmax(0,1fr)_auto]">
        <p className="m-0 break-all text-body-sm font-medium">
          {source.listUrl}
        </p>
        <div className="grid gap-1">
          <span className="text-body-xs text-muted-foreground">
            Last successful run
          </span>
          <span className="text-body-sm">
            {readableDate(source.lastSuccessAt)}
          </span>
        </div>
        <StatusText status={source.status} />
        <Link
          className={textLink}
          href={dashboardHref(projectId, { sourceId: source.id })}
        >
          View details
        </Link>
      </div>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className={muted}>Next run {readableDate(source.nextScheduledAt)}</p>
        <p className={muted}>
          Duration{" "}
          {source.durationMs === null
            ? "—"
            : `${(source.durationMs / 1000).toLocaleString(undefined, { maximumFractionDigits: 2 })} s`}
        </p>
        <p className={muted}>
          List items {source.listItemCount ?? "—"} · Extractions{" "}
          {source.normalExtractedRecordCount ?? "—"}
        </p>
        {run && (
          <Button variant="ghost" size="sm" disabled={disabled} onClick={run}>
            Run now
          </Button>
        )}
      </div>
    </li>
  );
}

export function ProjectOverview() {
  const { overviewPanel } = useProjectActivityContext();
  if (!overviewPanel) return null;
  const {
    project,
    jobs,
    version,
    failedJobs,
    retryJobs,
    loadingJobs,
    collecting,
    collect,
    collectionUnconfirmed,
    refreshActivity,
    refreshingActivity,
    failure,
    noActiveSources,
    attention,
    initialAnalysis,
  } = overviewPanel;
  const settingsHref = `/projects/${encodeURIComponent(project.id)}/settings`;
  return (
    <div className="grid gap-8">
      <div className="grid gap-2">
        <PageHeading
          title="Dashboard"
          description={
            initialAnalysis
              ? "Start analysis to review your sources and proposed fields."
              : "Review collection status and pick up where you left off."
          }
          eyebrow={
            <p className="m-0 text-body-xs uppercase text-muted-foreground">
              Project overview
            </p>
          }
          action={
            <>
              {" "}
              {initialAnalysis ? (
                <Button
                  disabled={initialAnalysis.pending}
                  onClick={initialAnalysis.start}
                >
                  {initialAnalysis.pending
                    ? "Starting analysis…"
                    : "Start analysis"}
                </Button>
              ) : (
                <Button disabled={collecting} onClick={() => collect()}>
                  {collecting ? "Requesting…" : "Run collection"}
                </Button>
              )}
            </>
          }
        />
        {collectionUnconfirmed ? (
          <UnconfirmedCollectionRequest
            request="collection"
            refresh={refreshActivity}
            refreshing={refreshingActivity}
          />
        ) : (
          failure && (
            <div className="grid justify-items-start gap-1">
              <p role="alert" className="m-0 text-body-sm text-destructive">
                {noActiveSources
                  ? "No active sources. Add a source in project settings before requesting collection."
                  : failure.message}
              </p>
              {noActiveSources && (
                <Link href={settingsHref} className={textLink}>
                  Manage sources
                </Link>
              )}
            </div>
          )
        )}
      </div>
      {(attention.length > 0 || project.currentAnalysisId) && (
        <section className="grid gap-4" aria-label="Needs your attention">
          <div className="flex items-center justify-between gap-3">
            <h2 className={sectionTitle}>Needs your attention</h2>
            {attention.length > 0 && (
              <span className={muted}>
                {attention.length}{" "}
                {attention.length === 1 ? "source" : "sources"}
              </span>
            )}
          </div>
          {project.currentAnalysisId && (
            <div className="grid gap-2 sm:flex sm:items-center sm:justify-between">
              <p className={muted}>Analysis · {statusLabel(project.status)}</p>
              <Link
                className={textLink}
                href={analysisHref(project.id, project.currentAnalysisId)}
              >
                View analysis
              </Link>
            </div>
          )}
          {attention.map(({ source, status, issue, previousIssue }) => (
            <div
              key={source.id}
              className="grid gap-2 py-2 sm:grid-cols-[minmax(0,1fr)_auto] sm:items-center"
            >
              <div className="grid gap-1">
                <p
                  className={`m-0 break-all text-body-sm ${status === "RECOVERING" ? "text-muted-foreground" : "text-destructive"}`}
                >
                  {statusLabel(status)} · {source.listUrl}
                </p>
                {issue && (
                  <p className="m-0 text-body-sm">
                    {previousIssue && "Last reported issue · "}
                    {issueTitle(issue)}
                  </p>
                )}
              </div>
              <Link
                className={textLink}
                href={dashboardHref(project.id, { sourceId: source.id })}
              >
                Review issue
              </Link>
            </div>
          ))}
        </section>
      )}
      <section className="grid gap-5" aria-label="Project overview">
        <h2 className={sectionTitle}>Project overview</h2>
        <Metrics
          values={[
            ["Last successful update", readableDate(project.lastSuccessAt)],
            ["Active API version", version],
            [
              "Recent activity",
              jobs[0] ? statusLabel(collectionResultStatus(jobs[0])) : "—",
            ],
          ]}
        />
      </section>
      <section className="grid gap-3" aria-label="Sources">
        <div className="flex items-center justify-between gap-3">
          <h2 className={sectionTitle}>Sources</h2>
          <span className={muted}>Collection status by source</span>
        </div>
        {project.sources.length ? (
          <ul className="m-0 list-none p-0">
            {project.sources.map((source) => (
              <SourceRow
                key={source.id}
                projectId={project.id}
                source={source}
                disabled={collecting}
                run={initialAnalysis ? undefined : () => collect(source.id)}
              />
            ))}
          </ul>
        ) : (
          <div className="grid justify-items-start gap-2">
            <p className={muted}>No sources are connected yet.</p>
            {!noActiveSources && (
              <Link href={settingsHref} className={textLink}>
                Manage sources
              </Link>
            )}
          </div>
        )}
        <p className={muted}>
          Scheduled collection runs per source. Manual requests do not change
          the schedule.
        </p>
      </section>
      <section className="grid gap-3" aria-label="Recent activity">
        <h2 className={sectionTitle}>Recent activity</h2>
        {project.currentJobId && (
          <Link
            className={textLink}
            href={dashboardHref(project.id, { jobId: project.currentJobId })}
          >
            View current task
          </Link>
        )}
        {failedJobs ? (
          <RetryNotice
            text="We couldn’t load recent tasks."
            retry={retryJobs}
          />
        ) : loadingJobs ? (
          <LoadingNotice>Loading tasks…</LoadingNotice>
        ) : jobs.length ? (
          <ul className="m-0 list-none p-0">
            {jobs.map((job) => (
              <li
                key={job.id}
                className={`${divider} grid gap-3 py-4 sm:grid-cols-[minmax(0,1fr)_auto] sm:items-center`}
              >
                <div className="grid gap-1">
                  <p className="m-0 text-body-sm">
                    {job.type.replaceAll("_", " ").toLowerCase()} ·{" "}
                    {statusLabel(collectionResultStatus(job))}
                  </p>
                  <p className={muted}>{readableDate(job.createdAt)}</p>
                </div>
                <Link
                  className={textLink}
                  href={dashboardHref(project.id, { jobId: job.id })}
                >
                  View task
                </Link>
              </li>
            ))}
          </ul>
        ) : (
          <p className={muted}>No tasks have been recorded.</p>
        )}
      </section>
    </div>
  );
}
