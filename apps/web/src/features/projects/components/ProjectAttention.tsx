import Link from "next/link";
import {
  muted,
  dashboardSectionTitle,
} from "@/shared/components/workspaceStyles";
import { statusLabel } from "../model/collectionStatus";
import {
  issueTitle,
  type sourceAttention,
} from "../model/sourceCollectionState";
import { analysisHref, dashboardHref } from "../model/projectLinks";
import type { ProjectDetails } from "../types/projectApi";
import { compactTextLink, textLink } from "./collectionStyles";

const detailText = "m-0 text-body-xs-relaxed text-muted-foreground";

export function ProjectAttention({
  project,
  attention,
  activeVersion,
}: {
  project: ProjectDetails;
  attention: ReturnType<typeof sourceAttention>;
  activeVersion: number | null | undefined;
}) {
  return (
    <section className="grid gap-3" aria-label="Needs your attention">
      <div className="flex items-center justify-between gap-3 lg:py-1">
        <h2 className={dashboardSectionTitle}>Needs your attention</h2>
        {attention.length > 0 && (
          <span className={detailText}>
            {attention.length} {attention.length === 1 ? "source" : "sources"}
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
          className="grid gap-2 py-2 sm:grid-cols-[minmax(0,1fr)_auto] sm:items-center lg:min-h-dashboard-attention"
        >
          <div className="grid gap-1">
            <p
              className={`m-0 wrap-anywhere text-body-sm font-medium ${status === "RECOVERING" ? "text-muted-foreground" : "text-destructive"}`}
            >
              <span className="uppercase">{statusLabel(status)}</span> ·{" "}
              {source.listUrl}
            </p>
            {issue && (
              <p className="m-0 text-stat-value">
                {previousIssue && "Last reported issue · "}
                {issueTitle(issue)}
              </p>
            )}
            <p className="m-0 text-body-sm-relaxed text-muted-foreground">
              {activeVersion === null
                ? "This project has no published data yet. "
                : activeVersion !== undefined && source.lastSuccessAt
                  ? "The last successful data remains available. "
                  : ""}
              Review this source.
            </p>
          </div>
          <Link
            className={compactTextLink}
            href={dashboardHref(project.id, { sourceId: source.id })}
          >
            Review issue
          </Link>
        </div>
      ))}
    </section>
  );
}
