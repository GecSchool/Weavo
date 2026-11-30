import type { ReactNode } from "react";
import { divider } from "@/shared/components/workspaceStyles";

export function RecentProjectTaskRowLayout({
  title,
  detail,
  action,
  ariaHidden,
}: {
  title: ReactNode;
  detail: ReactNode;
  action: ReactNode;
  ariaHidden?: boolean;
}) {
  return (
    <li aria-hidden={ariaHidden} className={`${divider} pt-3`}>
      <div className="grid gap-3 py-3 sm:grid-cols-[minmax(0,1fr)_auto] sm:items-center lg:min-h-dashboard-task-row">
        <div className="grid min-w-0 gap-0.5">
          <div className="text-body-sm font-medium">{title}</div>
          <div className="text-body-xs-relaxed text-muted-foreground">
            {detail}
          </div>
        </div>
        {action}
      </div>
    </li>
  );
}
