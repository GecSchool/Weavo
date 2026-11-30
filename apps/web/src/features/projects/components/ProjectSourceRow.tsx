import Link from "next/link";
import { Button } from "@/shared/components/ui/Button";
import { readableDate } from "@/shared/model/readableDate";
import { dashboardHref } from "../model/projectLinks";
import type { ProjectSource } from "../types/projectApi";
import { compactTextLink } from "./collectionStyles";
import {
  ProjectSourceRowLayout,
  sourceRowDetailText,
} from "./ProjectSourceRowLayout";
import { StatusText } from "./StatusText";

export function ProjectSourceRow({
  source,
  projectId,
  run,
  disabled,
}: {
  source: ProjectSource;
  projectId: string;
  run?: () => void;
  disabled: boolean;
}) {
  const duration =
    source.durationMs === null
      ? "—"
      : `${(source.durationMs / 1000).toLocaleString("en", { maximumFractionDigits: 2 })} s`;

  return (
    <ProjectSourceRowLayout
      url={source.listUrl}
      lastRun={
        <div className="grid gap-0.5">
          <span className={sourceRowDetailText}>Last successful run</span>
          <div>{readableDate(source.lastSuccessAt)}</div>
        </div>
      }
      status={<StatusText status={source.status} />}
      details={
        <Link
          className={`${compactTextLink} justify-self-start`}
          href={dashboardHref(projectId, { sourceId: source.id })}
        >
          View details
        </Link>
      }
      nextRun={<>Next run {readableDate(source.nextScheduledAt)}</>}
      duration={<>Duration {duration}</>}
      counts={
        <>
          List items {source.listItemCount ?? "—"} · Extractions{" "}
          {source.normalExtractedRecordCount ?? "—"}
        </>
      }
      run={
        run && (
          <Button
            variant="ghost"
            size="sm"
            disabled={disabled}
            onClick={run}
            className="justify-self-start"
          >
            Run now
          </Button>
        )
      }
    />
  );
}
