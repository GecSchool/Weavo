"use client";

import { LoadingTable } from "@/shared/components/LoadingTable";
import { RetryNotice } from "@/shared/components/RetryNotice";
import { Button } from "@/shared/components/ui/Button";
import { Icon } from "@/shared/components/ui/Icon";
import { Table } from "@/shared/components/ui/Table";
import {
  dashboardTitle,
  divider,
  muted,
  sectionTitle,
} from "@/shared/components/workspaceStyles";
import { readableDate } from "@/shared/model/readableDate";
import Link from "next/link";
import {
  issueExplanation,
  issueTitle,
  jobFinished,
  recheckStatus,
  sourceCollectionDetailState,
  sourceResultStatus,
  statusLabel,
} from "../model/collectionStatus";
import { useProjectActivityContext } from "../model/projectActivityContext";
import { dashboardHref } from "../model/useProjectDashboard";
import { analysisHref } from "../model/useProjects";
import { BackToDashboard } from "./BackToDashboard";
import { linkStyle, textLink } from "./collectionStyles";
import { Metrics } from "./Metrics";
import { StatusText } from "./StatusText";
import { UnconfirmedCollectionRequest } from "./UnconfirmedCollectionRequest";

export function SourceCollectionDetails() {
  const sourcePanel = useProjectActivityContext("sourcePanel");
  if (!sourcePanel) return null;
  const {
    projectId,
    source,
    jobs,
    loading,
    checkingAccount,
    failed,
    retry,
    request,
    requestFailed,
    requestUnconfirmed,
    refreshActivity,
    refreshingActivity,
    rechecking,
    activeVersion,
    recheckJob,
    recheckPending,
    recheckStatusFailed,
    retryRecheckStatus,
    analysisId,
  } = sourcePanel;
  const {
    latest,
    history,
    problem,
    issue,
    overviewStatus,
    requiresRecheck,
    mayRequest,
  } = sourceCollectionDetailState(
    jobs,
    source,
    recheckJob,
    recheckPending,
    failed,
    checkingAccount,
  );
  const projectPath = `/projects/${encodeURIComponent(projectId)}`;
  return (
    <div className="grid gap-8">
      <BackToDashboard projectId={projectId} />
      <header className="grid gap-2">
        <p className={muted}>Dashboard / Source detail</p>
        <h1 className={dashboardTitle}>
          {analysisId && recheckPending
            ? "Recheck requested"
            : issueTitle(issue)}
        </h1>
        {issue && (
          <p className={muted}>
            {analysisId && recheckPending
              ? "A new analysis has been requested for this source."
              : "Review the source and choose what to do next."}
          </p>
        )}
      </header>
      <section
        aria-label="Source overview"
        className="grid justify-items-start gap-3"
      >
        {failed && latest && (
          <p className={muted}>
            Showing the last loaded collection summary. Refresh the collection
            history before requesting a recheck.
          </p>
        )}
        <StatusText status={overviewStatus} />
        {/^https?:\/\//i.test(source.listUrl) ? (
          <a
            href={source.listUrl}
            target="_blank"
            rel="noreferrer"
            className="flex items-center gap-2 break-all text-body-sm text-foreground underline-offset-4 hover:underline"
          >
            {source.listUrl} <Icon name="external-link" size="sm" />
          </a>
        ) : (
          <p className={muted}>{source.listUrl}</p>
        )}
        {issue && <p className={muted}>{issueExplanation(issue)}</p>}
        {problem && latest && problem.job.id !== latest.job.id && (
          <p className={muted}>
            The issue remains open. Check the latest collection below.
          </p>
        )}
        {requiresRecheck &&
          activeVersion !== undefined &&
          (activeVersion !== null && source.lastSuccessAt ? (
            <p className={muted}>The last successful data remains available.</p>
          ) : activeVersion === null ? (
            <p className={muted}>This project has no published data yet.</p>
          ) : null)}
        <div className="flex flex-wrap gap-2">
          {requiresRecheck && (
            <Button disabled={!mayRequest || rechecking} onClick={request}>
              {rechecking
                ? "Requesting…"
                : recheckPending
                  ? "Recheck requested"
                  : "Recheck source"}
            </Button>
          )}
          <Link
            className={linkStyle}
            href={`${projectPath}/collection-settings`}
          >
            Review source settings
          </Link>
          <Link
            className={linkStyle}
            href={`${projectPath}/settings?source=${encodeURIComponent(source.id)}`}
          >
            Review source removal
          </Link>
        </div>
        {requestUnconfirmed ? (
          <UnconfirmedCollectionRequest
            request="recheck"
            refresh={refreshActivity}
            refreshing={refreshingActivity}
          />
        ) : (
          requestFailed && (
            <p role="alert" className="m-0 text-body-sm text-destructive">
              We couldn’t request another analysis. Try again.
            </p>
          )
        )}
        {recheckStatusFailed ? (
          <RetryNotice
            text="We couldn’t verify the recheck status."
            retry={retryRecheckStatus}
          />
        ) : (
          analysisId && (
            <div className="grid gap-2" role="status">
              <p className={muted}>
                {recheckJob
                  ? `Recheck · ${statusLabel(recheckStatus(recheckJob))}`
                  : "Recheck requested · Waiting for task status"}
              </p>
              {recheckStatus(recheckJob) === "ANALYSIS_FINISHED" && (
                <p className={muted}>
                  Follow the latest collection results to check whether the
                  source is working again.
                </p>
              )}
              {(!recheckJob || !jobFinished(recheckJob)) && (
                <p className={muted}>
                  The current issue remains visible while the request is
                  processed.
                </p>
              )}
            </div>
          )
        )}
        {analysisId && (
          <Link
            className={linkStyle}
            href={analysisHref(projectId, analysisId)}
          >
            View analysis
          </Link>
        )}
      </section>
      <section
        className={`${divider} grid gap-4 pt-6`}
        aria-label="Latest collection"
      >
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 className={sectionTitle}>Latest collection</h2>
          {latest && (
            <Link
              className={textLink}
              href={dashboardHref(projectId, { jobId: latest.job.id })}
            >
              View latest collection
            </Link>
          )}
        </div>
        <Metrics
          values={[
            [
              "List items found",
              (latest ? latest.result.listItemCount : source.listItemCount) ??
                "—",
            ],
            [
              "Successful extractions",
              (latest
                ? latest.result.normalExtractedRecordCount
                : source.normalExtractedRecordCount) ?? "—",
            ],
            ["Last successful collection", readableDate(source.lastSuccessAt)],
          ]}
        />
      </section>
      <section
        className={`${divider} grid gap-3 pt-6`}
        aria-label="Recent collections"
      >
        <h2 className={sectionTitle}>Recent collections</h2>
        <p className={muted}>
          Counts reflect each collection and do not establish why a result is
          empty.
        </p>
        {failed ? (
          <RetryNotice
            text="We couldn’t load the collection history."
            retry={retry}
          />
        ) : loading ? (
          <LoadingTable
            label="Loading collections…"
            columns={[
              "Collection time",
              "List items",
              "Successful extractions",
              "Result",
            ]}
          />
        ) : history.length ? (
          <Table variant="plain">
            <thead className="text-body-xs text-muted-foreground">
              <tr>
                {[
                  "Collection time",
                  "List items",
                  "Successful extractions",
                  "Result",
                ].map((label) => (
                  <th className="px-2 py-3 font-normal" key={label}>
                    {label}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {history.map(({ job, result }) => (
                <tr key={job.id} className={divider}>
                  <td className="p-2">{readableDate(job.createdAt)}</td>
                  <td className="p-2">{result.listItemCount ?? "—"}</td>
                  <td className="p-2">
                    {result.normalExtractedRecordCount ?? "—"}
                  </td>
                  <td className="p-2">
                    <StatusText status={sourceResultStatus(result)} />
                  </td>
                </tr>
              ))}
            </tbody>
          </Table>
        ) : (
          <p className={muted}>No collections yet.</p>
        )}
      </section>
    </div>
  );
}
