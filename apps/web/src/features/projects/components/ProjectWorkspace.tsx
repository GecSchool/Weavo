import type { WorkspaceNavigate } from "@/shared/types/WorkspaceNavigation";
import Link from "next/link";
import type { ReactNode } from "react";
import { Icon } from "@/shared/components/ui/Icon";
import { WorkspaceShell } from "@/shared/components/WorkspaceShell";

const sections = [
  ["Dashboard", ""],
  ["Data", "data"],
  ["API access", "api-access"],
  ["Collection settings", "collection-settings"],
  ["Project settings", "settings"],
] as const;

type Props = {
  projectId?: string;
  name: string;
  section: (typeof sections)[number][0];
  viewer?: string;
  onNavigate?: WorkspaceNavigate;
  children: ReactNode;
};

export function ProjectWorkspace({
  projectId,
  name,
  section,
  viewer,
  onNavigate,
  children,
}: Props) {
  const root = projectId ? `/projects/${encodeURIComponent(projectId)}` : null;
  return (
    <WorkspaceShell
      title={root ? `Projects / ${name}` : "Projects"}
      headerAction={viewer}
      onNavigate={onNavigate}
      footer={
        <Link
          href="/account/settings"
          onNavigate={onNavigate}
          className="block p-3 text-label-sm text-muted-foreground no-underline hover:underline"
        >
          Account settings
        </Link>
      }
      navigation={
        <>
          <Link
            href="/projects"
            onNavigate={onNavigate}
            className="flex items-center gap-2 text-body-xs-relaxed text-muted-foreground no-underline hover:underline"
          >
            <Icon name="back" size="sm" /> All projects
          </Link>
          {root && (
            <span className="mb-4 wrap-anywhere text-label-sm">{name}</span>
          )}
          {sections.map(([title, segment]) => {
            const current = title === section ? "page" : undefined;
            const className = `rounded-md px-3 text-label-sm flex min-h-workspace-nav-row items-center ${current ? "bg-background text-foreground" : "text-muted-foreground"}`;
            return root ? (
              <Link
                key={title}
                href={segment ? `${root}/${segment}` : root}
                onNavigate={onNavigate}
                aria-current={current}
                className={`${className} no-underline hover:bg-background`}
              >
                {title}
              </Link>
            ) : (
              <span
                key={title}
                role="link"
                aria-disabled="true"
                aria-current={current}
                className={className}
              >
                {title}
              </span>
            );
          })}
        </>
      }
    >
      {children}
    </WorkspaceShell>
  );
}
