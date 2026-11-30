"use client";

import type { WorkspaceNavigate } from "@/shared/types/WorkspaceNavigation";
import Link from "next/link";
import { usePathname } from "next/navigation";
import { useEffect, useRef, useState } from "react";
import { LoadingPlaceholder } from "@/shared/components/LoadingPlaceholder";
import { Button } from "@/shared/components/ui/Button";
import { Icon } from "@/shared/components/ui/Icon";
import { Skeleton } from "@/shared/components/ui/Skeleton";
import { dashboardHref } from "../model/projectLinks";
import { useProjectSwitcher } from "../model/useProjectSwitcher";

const ready = ["Ready", "text-status-ready"] as const;
const statusStyles = new Map<string, readonly [string, string]>([
  ["READY", ready],
  ["ACTIVE", ready],
  ["ANALYZING", ["Analyzing", "text-status-progress"]],
  ["APPLYING", ["Applying", "text-status-progress"]],
  ["AWAITING_APPROVAL", ["Awaiting approval", "text-status-attention"]],
  ["NEEDS_REVIEW", ["Needs review", "text-status-attention"]],
  ["DELETING", ["Deleting", "text-muted-foreground"]],
  ["DELETE_FAILED", ["Deletion needs review", "text-destructive"]],
]);
const projectRow = "grid min-w-0 gap-0.5 rounded-md px-3 py-2 text-label-sm";
const projectActionFeedback =
  "hover:bg-secondary-hover focus-visible:outline-1 focus-visible:outline-ring focus-visible:-outline-offset-1 motion-safe:transition-colors motion-safe:duration-(--duration-ui-fast) motion-safe:ease-out";

export function ProjectSwitcher({
  projectId,
  name,
  onNavigate,
  placement = "sidebar",
  showLoadingSkeleton = true,
}: {
  projectId: string;
  name: string;
  onNavigate?: WorkspaceNavigate;
  placement?: "sidebar" | "header";
  showLoadingSkeleton?: boolean;
}) {
  const projects = useProjectSwitcher();
  const pathname = usePathname();
  const details = useRef<HTMLDetailsElement>(null);
  const summary = useRef<HTMLElement>(null);
  const [opening, setOpening] = useState<number>();

  useEffect(() => {
    if (details.current) details.current.open = false;
  }, [pathname]);

  if (projects.pending) {
    if (!showLoadingSkeleton) {
      return (
        <div className="flex min-h-workspace-nav-row min-w-0 items-center px-3 text-label-xs">
          <span className="truncate">
            {placement === "header" && (
              <span className="text-muted-foreground">Projects / </span>
            )}
            {name}
          </span>
        </div>
      );
    }
    return (
      <LoadingPlaceholder label="Loading projects…">
        <div className="flex min-h-workspace-nav-row items-center px-3">
          <Skeleton className="h-4 w-3/4 min-h-0! bg-border" />
        </div>
      </LoadingPlaceholder>
    );
  }

  return (
    <details
      ref={details}
      className="group/projects min-w-0"
      onToggle={(event) => {
        const open = event.currentTarget.open;
        setOpening((previous) => (open ? (previous ?? 0) + 1 : undefined));
      }}
      onKeyDown={(event) => {
        if (
          event.key !== "Escape" ||
          event.defaultPrevented ||
          !details.current?.open
        )
          return;
        details.current.open = false;
        summary.current?.focus();
        event.stopPropagation();
      }}
    >
      <summary
        ref={summary}
        aria-label={`Switch project, current project ${name}`}
        className={`flex min-h-workspace-nav-row cursor-pointer list-none items-center justify-between gap-2 rounded-md px-3 text-label-xs [&::-webkit-details-marker]:hidden ${projectActionFeedback}`}
      >
        <span className="min-w-0 truncate" title={name}>
          {placement === "header" && (
            <span className="text-muted-foreground">Projects / </span>
          )}
          {name}
        </span>
        <Icon
          name="chevron-down"
          size="sm"
          className="text-muted-foreground group-open/projects:rotate-180"
        />
      </summary>
      {opening !== undefined && (
        <div
          key={opening}
          className="mt-1 grid grid-rows-[1fr] motion-safe:animate-disclosure-open"
        >
          <div className="grid min-h-0 gap-1 overflow-hidden">
            {!!projects.items?.length && (
              <ul
                aria-label="Projects"
                className="m-0 grid list-none gap-1 p-0"
              >
                {projects.items.map((item) => {
                  const current = item.id === projectId;
                  const [status, tone] = statusStyles.get(item.status) ?? [
                    item.status.replaceAll("_", " ").toLowerCase(),
                    "text-muted-foreground",
                  ];
                  const label = (
                    <>
                      <span className="wrap-anywhere">{item.name}</span>
                      <span className={`text-body-xs ${tone}`}>{status}</span>
                    </>
                  );
                  return (
                    <li key={item.id}>
                      {item.kind === "available" && !current ? (
                        <Link
                          href={dashboardHref(item.id)}
                          onNavigate={onNavigate}
                          className={`${projectRow} text-foreground no-underline ${projectActionFeedback}`}
                        >
                          {label}
                        </Link>
                      ) : (
                        <span
                          aria-current={current || undefined}
                          aria-disabled={item.kind === "blocked" || undefined}
                          className={`${projectRow} ${current ? "bg-neutral-922 text-foreground" : "text-muted-foreground"}`}
                        >
                          {label}
                        </span>
                      )}
                    </li>
                  );
                })}
              </ul>
            )}
            {projects.failed && (
              <Button
                variant="ghost"
                size="sm"
                onClick={projects.retry}
                disabled={projects.retrying}
                className="justify-start"
              >
                Retry projects
              </Button>
            )}
            {placement === "sidebar" && (
              <div className="border-0 border-t border-solid border-border pt-1">
                <Link
                  href="/projects/new"
                  onNavigate={onNavigate}
                  className={`flex min-h-(--size-control-sm) items-center gap-2 rounded-md px-3 text-label-xs text-foreground no-underline ${projectActionFeedback}`}
                >
                  <Icon name="add" size="sm" />
                  New project
                </Link>
              </div>
            )}
          </div>
        </div>
      )}
    </details>
  );
}
