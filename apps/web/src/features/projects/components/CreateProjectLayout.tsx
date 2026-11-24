import Link from "next/link";
import type { ComponentProps, ReactNode } from "react";
import { Icon } from "@/shared/components/ui/Icon";
import { ProjectsHeader } from "./ProjectsHeader";
export function CreateProjectLayout({
  name,
  onNavigate,
  children,
  intro,
}: {
  name?: string;
  onNavigate?: ComponentProps<typeof Link>["onNavigate"];
  children: ReactNode;
  intro?: ReactNode;
}) {
  return (
    <>
      <ProjectsHeader name={name} onNavigate={onNavigate} />
      <main className="mx-auto grid w-full max-w-project-create gap-8 px-6 py-8 font-ui text-foreground lg:px-0 lg:py-auth-back">
        <Link
          href="/projects"
          onNavigate={onNavigate}
          className="flex w-fit items-center gap-2 text-body-sm text-foreground no-underline hover:underline"
        >
          <Icon name="back" size="sm" /> All projects
        </Link>
        {intro}
        {children}
      </main>
    </>
  );
}
