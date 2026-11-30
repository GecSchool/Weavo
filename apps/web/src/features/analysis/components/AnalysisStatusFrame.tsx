import Link from "next/link";
import type { ReactNode } from "react";
import { ProjectsHeader } from "@/features/projects/components/ProjectsHeader";
import { Icon } from "@/shared/components/ui/Icon";

export function AnalysisStatusFrame({
  viewer,
  dashboard,
  children,
}: {
  viewer?: string;
  dashboard?: string;
  children: ReactNode;
}) {
  const back = "flex w-fit items-center gap-2 text-label-xs";
  const label = (
    <>
      <Icon name="back" size="sm" />{" "}
      {dashboard ? "Back to dashboard" : "Dashboard"}
    </>
  );
  return (
    <>
      <ProjectsHeader name={viewer} accountPending={!viewer} />
      <main className="mx-auto grid w-full max-w-project-create gap-8 px-6 py-8 font-ui text-foreground lg:px-0 lg:pt-workspace-header lg:pb-auth-back">
        {dashboard ? (
          <Link
            href={dashboard}
            className={`${back} text-foreground no-underline hover:underline`}
          >
            {label}
          </Link>
        ) : (
          <span
            role="link"
            aria-disabled="true"
            className={`${back} text-muted-foreground`}
          >
            {label}
          </span>
        )}
        {children}
      </main>
    </>
  );
}
