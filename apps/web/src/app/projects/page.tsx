import Link from "next/link";
import { ProjectsList } from "@/features/projects/components/ProjectsList";
import { ProjectIndexHeader } from "@/features/projects/components/ProjectIndexHeader";
import { buttonClasses } from "@/shared/components/ui/Button";

export default function ProjectsPage() {
  return (
    <ProjectIndexHeader>
      <main className="mx-auto w-full max-w-project-list px-6 py-8 font-ui text-foreground lg:px-0 lg:py-workspace-header">
        <div className="mb-7 flex flex-wrap items-start justify-between gap-4 lg:min-h-project-list-heading">
          <div className="grid gap-2">
            <h1 className="m-0 text-auth-heading leading-auth-heading font-semibold">
              Projects
            </h1>
            <p className="m-0 text-body-sm leading-body-sm text-muted-foreground">
              Manage the sources and data in each project.
            </p>
          </div>
          <Link
            href="/projects/new"
            className={buttonClasses({ className: "no-underline" })}
          >
            New project
          </Link>
        </div>
        <ProjectsList />
      </main>
    </ProjectIndexHeader>
  );
}
