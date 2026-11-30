"use client";

import Link from "next/link";
import { useContext } from "react";
import { ProjectIndexAccount } from "../model/projectIndexAccount";
import { Button, buttonClasses } from "@/shared/components/ui/Button";
import { ProjectsListSkeleton } from "./ProjectsListSkeleton";
import { useProjects } from "../model/useProjects";
import { ProjectsTable } from "./ProjectsTable";

const listState =
  "flex min-h-project-list-empty flex-col items-center justify-center gap-3.5 px-4 py-8 text-center";

export function ProjectsList() {
  const userId = useContext(ProjectIndexAccount);
  const {
    projects,
    rows,
    empty,
    startFailed,
    starting,
    hasDeleting,
    hasFailedDeletion,
    retryList,
    startAnalysis,
    clearResumedCreation,
  } = useProjects(userId);
  const hasProjects = rows.length > 0;
  return (
    <>
      {projects.isPending && <ProjectsListSkeleton />}
      {projects.isError && (
        <section
          className={
            hasProjects
              ? "mb-4 flex flex-wrap items-center justify-between gap-3"
              : listState
          }
        >
          {!hasProjects && (
            <h2 className="m-0 text-title-lg">Could not load projects</h2>
          )}
          <p
            className="m-0 text-body-sm leading-body-sm text-muted-foreground"
            role="alert"
          >
            {hasProjects
              ? "Could not refresh your projects. Showing the last loaded list."
              : "We could not load your projects. Please try again."}
          </p>
          <Button
            variant="outline"
            onClick={retryList}
            disabled={projects.isFetching}
          >
            {projects.isFetching ? "Retrying…" : "Try again"}
          </Button>
        </section>
      )}
      {empty && (
        <section className={listState}>
          <h2 className="m-0 text-title-lg">No projects yet</h2>
          <p className="m-0 text-body-sm leading-body-sm text-muted-foreground">
            Create a project to connect public sources and review the data you
            want to collect.
          </p>
          <Link
            href="/projects/new"
            className={buttonClasses({ className: "no-underline" })}
          >
            Create project
          </Link>
        </section>
      )}
      {startFailed && (
        <p role="alert" className="mb-4 text-body-sm text-destructive">
          We couldn’t start analysis. Try again.
        </p>
      )}
      {hasDeleting && (
        <p
          className="fixed inset-x-4 bottom-4 z-20 m-0 rounded-lg border border-solid border-border bg-background px-4 py-3 text-body-sm text-foreground shadow-ui-popover sm:right-6 sm:left-auto"
          role="status"
        >
          Project deletion was requested. Cleanup continues in the background.
        </p>
      )}
      {hasFailedDeletion && (
        <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
          <p
            className="m-0 text-body-sm leading-body-sm text-muted-foreground"
            role="status"
          >
            Cleanup could not finish for some projects. Those projects remain
            unavailable. Refresh the list after server cleanup is retried.
          </p>
          {!projects.isError && (
            <Button
              variant="outline"
              size="sm"
              onClick={retryList}
              disabled={projects.isFetching}
            >
              {projects.isFetching ? "Refreshing…" : "Refresh projects"}
            </Button>
          )}
        </div>
      )}

      {hasProjects && (
        <ProjectsTable
          rows={rows}
          starting={starting}
          startAnalysis={startAnalysis}
          clearResumedCreation={clearResumedCreation}
        />
      )}
    </>
  );
}
