import type { ReactNode } from "react";
import { divider } from "@/shared/components/workspaceStyles";

export const sourceRowDetailText =
  "m-0 text-body-xs-relaxed text-muted-foreground";

export function ProjectSourceRowLayout({
  url,
  lastRun,
  status,
  details,
  nextRun,
  duration,
  counts,
  run,
  ariaHidden,
}: {
  url: ReactNode;
  lastRun: ReactNode;
  status: ReactNode;
  details: ReactNode;
  nextRun: ReactNode;
  duration: ReactNode;
  counts: ReactNode;
  run?: ReactNode;
  ariaHidden?: boolean;
}) {
  return (
    <li aria-hidden={ariaHidden} className={`${divider} pt-3`}>
      <div className="grid gap-3 lg:min-h-dashboard-source-row lg:content-start lg:gap-5.5 lg:py-3">
        <div className="grid items-center gap-3 sm:grid-cols-2 lg:min-h-13 lg:grid-cols-[minmax(0,300fr)_minmax(0,230fr)_minmax(0,160fr)_minmax(0,262fr)] lg:gap-x-4">
          <div className="min-w-0 wrap-anywhere text-body-sm font-medium">
            {url}
          </div>
          <div className="grid min-h-[calc(var(--text-body-xs-relaxed--line-height)+var(--text-body-sm-relaxed--line-height)+var(--spacing)*0.5)] min-w-0 content-center text-body-sm-relaxed">
            {lastRun}
          </div>
          <div className="grid min-w-0 text-body-xs">{status}</div>
          {details}
        </div>
        <div className="flex flex-wrap items-center gap-x-3 gap-y-2 lg:grid lg:min-h-9 lg:w-full lg:max-w-dashboard-source-details-width lg:grid-cols-[repeat(3,minmax(0,190fr))_minmax(0,334fr)]">
          <div className={sourceRowDetailText}>{nextRun}</div>
          <div className={sourceRowDetailText}>{duration}</div>
          <div className={sourceRowDetailText}>{counts}</div>
          {run}
        </div>
      </div>
    </li>
  );
}
