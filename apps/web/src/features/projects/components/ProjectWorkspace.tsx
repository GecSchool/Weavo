import type { WorkspaceNavigate } from "@/shared/types/WorkspaceNavigation";
import Link from "next/link";
import type { ReactNode } from "react";
import { WorkspaceShell } from "@/shared/components/WorkspaceShell";
import { buttonClasses } from "@/shared/components/ui/Button";
import { Icon } from "@/shared/components/ui/Icon";
import { workspaceHomeHref } from "@/shared/model/workspaceLinks";
import { ProjectSwitcher } from "./ProjectSwitcher";

import {
  projectSectionHref,
  projectSections,
  type ProjectSection,
} from "../model/projectLinks";

type Props = {
  projectId?: string;
  name?: string;
  section: ProjectSection["title"] | "Account settings";
  viewer?: string;
  accountStandalone?: boolean;
  onNavigate?: WorkspaceNavigate;
  children: ReactNode;
};

export function ProjectWorkspace({
  projectId,
  name = "Project",
  section,
  viewer,
  accountStandalone = false,
  onNavigate,
  children,
}: Props) {
  const accountSettings = section === "Account settings";
  const accountOnly = accountSettings && accountStandalone;
  const pendingSwitcher = (
    <div className="flex min-h-workspace-nav-row items-center px-3 text-label-xs text-muted-foreground">
      Projects
    </div>
  );
  return (
    <WorkspaceShell
      loading={!projectId && !accountOnly}
      title={accountSettings ? "Account" : undefined}
      mobileHeader={
        !accountOnly && (
          <div className="flex min-w-0 items-start gap-2 py-1">
            <div className="min-w-0 flex-1">
              {projectId ? (
                <ProjectSwitcher
                  projectId={projectId}
                  name={name}
                  showLoadingSkeleton={section !== "Dashboard"}
                  onNavigate={onNavigate}
                  placement="header"
                />
              ) : (
                pendingSwitcher
              )}
            </div>
            {projectId && (
              <div className="flex min-h-workspace-nav-row shrink-0 items-center">
                <Link
                  href="/projects/new"
                  onNavigate={onNavigate}
                  className={buttonClasses({
                    variant: "outline",
                    size: "sm",
                    className: "no-underline",
                  })}
                >
                  <Icon name="add" size="sm" />
                  New project
                </Link>
              </div>
            )}
          </div>
        )
      }
      navigationIntro={
        accountOnly ? undefined : projectId ? (
          <ProjectSwitcher
            projectId={projectId}
            name={name}
            showLoadingSkeleton={section !== "Dashboard"}
            onNavigate={onNavigate}
          />
        ) : (
          pendingSwitcher
        )
      }
      headerAction={viewer}
      onNavigate={onNavigate}
      footer={
        projectId || accountOnly ? (
          <Link
            href="/account/settings"
            onNavigate={onNavigate}
            aria-current={accountSettings ? "page" : undefined}
            className={`block rounded-md p-3 text-label-sm no-underline focus-visible:outline-1 focus-visible:outline-ring motion-safe:transition-colors motion-safe:duration-(--duration-ui-fast) ${accountSettings ? "bg-neutral-922 font-semibold text-foreground" : "text-muted-foreground hover:bg-secondary-hover hover:text-foreground"}`}
          >
            Account settings
          </Link>
        ) : accountSettings ? (
          <span
            role="link"
            aria-current="page"
            aria-disabled="true"
            className="block rounded-md bg-neutral-922 p-3 text-label-sm font-semibold text-foreground"
          >
            Account settings
          </span>
        ) : undefined
      }
      navigation={
        accountOnly ? (
          <Link
            href={workspaceHomeHref}
            onNavigate={onNavigate}
            className="flex w-fit items-center gap-2 text-body-xs-relaxed text-muted-foreground no-underline hover:underline"
          >
            <Icon name="back" size="sm" /> Dashboard
          </Link>
        ) : (
          <>
            {Object.values(projectSections).map(({ title, segment }) => {
              const current = title === section;
              const row = `flex min-h-workspace-nav-row items-center rounded-md px-3 text-label-sm ${current ? "bg-neutral-922 font-semibold text-foreground" : "text-muted-foreground"}`;
              if (!projectId) {
                return (
                  <span
                    key={title}
                    role="link"
                    aria-disabled="true"
                    aria-current={current ? "page" : undefined}
                    className={row}
                  >
                    {title}
                  </span>
                );
              }
              return (
                <Link
                  key={title}
                  href={projectSectionHref(projectId, segment)}
                  onNavigate={onNavigate}
                  aria-current={current ? "page" : undefined}
                  className={`${row} group/nav-item no-underline focus-visible:outline-1 focus-visible:outline-ring motion-safe:transition-colors motion-safe:duration-(--duration-ui-fast) motion-safe:ease-out ${current ? "" : "hover:bg-secondary-hover hover:text-foreground"}`}
                >
                  <span className="motion-safe:transition-transform motion-safe:duration-(--duration-ui-fast) motion-safe:ease-out motion-safe:group-hover/nav-item:translate-x-0.5 motion-safe:group-focus-visible/nav-item:translate-x-0.5">
                    {title}
                  </span>
                </Link>
              );
            })}
          </>
        )
      }
    >
      {children}
    </WorkspaceShell>
  );
}
