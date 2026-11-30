import Link from "next/link";
import type { ComponentProps, ReactNode } from "react";
import { Icon } from "@/shared/components/ui/Icon";
import { workspaceHomeHref } from "@/shared/model/workspaceLinks";
import { ProjectsHeader } from "./ProjectsHeader";
export function CreateProjectLayout({
  name,
  accountPending,
  onNavigate,
  children,
  intro,
  hasProjects,
}: {
  name?: string;
  accountPending?: boolean;
  onNavigate?: ComponentProps<typeof Link>["onNavigate"];
  children: ReactNode;
  intro?: ReactNode;
  hasProjects?: boolean;
}) {
  return (
    <>
      <ProjectsHeader
        name={name}
        onNavigate={onNavigate}
        accountPending={accountPending}
      />
      <main className="mx-auto grid w-full max-w-project-create gap-8 px-6 py-8 font-ui text-foreground lg:px-0 lg:pt-workspace-header lg:pb-auth-back">
        <Link
          href={hasProjects ? workspaceHomeHref : "/"}
          onNavigate={onNavigate}
          className="flex w-fit items-center gap-2 text-label-xs text-foreground no-underline hover:underline"
        >
          <Icon name="back" size="sm" /> {hasProjects ? "Dashboard" : "Home"}
        </Link>
        {intro}
        {children}
      </main>
    </>
  );
}
