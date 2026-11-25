import Link from "next/link";
import { Button, buttonClasses } from "@/shared/components/ui/Button";
import { Table } from "@/shared/components/ui/Table";
import { ProjectLinkProgress } from "./ProjectLinkProgress";
import type { ProjectListRow } from "../model/projectListState";

const statusLabels: Record<string, string> = {
  READY: "Ready",
  ACTIVE: "Ready",
  ANALYZING: "Analyzing",
  AWAITING_APPROVAL: "Awaiting approval",
  APPLYING: "Applying",
  NEEDS_REVIEW: "Needs review",
  DELETING: "Deleting",
  DELETE_FAILED: "Deletion needs review",
};

const actionLink = buttonClasses({
  variant: "ghost",
  size: "sm",
  className: "no-underline",
});

function lastUpdate(value: string | null) {
  if (!value) return "Not available yet";
  const date = new Date(value);
  return Number.isNaN(date.valueOf())
    ? "Not available yet"
    : new Intl.DateTimeFormat(undefined, {
        month: "short",
        day: "numeric",
        hour: "numeric",
        minute: "2-digit",
      }).format(date);
}

export function ProjectsTable({
  rows,
  startAnalysis,
  starting,
  clearResumedCreation,
}: {
  rows: ProjectListRow[];
  startAnalysis: (id: string) => void;
  starting: boolean;
  clearResumedCreation: (id: string) => void;
}) {
  return (
    <Table
      variant="plain"
      containerProps={{ className: "overflow-visible" }}
      role="table"
      className="block md:table lg:table-fixed"
    >
      <caption className="sr-only">Your projects</caption>
      <thead
        role="rowgroup"
        className="sr-only text-body-xs text-muted-foreground md:not-sr-only md:table-header-group"
      >
        <tr role="row">
          <th
            role="columnheader"
            scope="col"
            className="w-2/5 py-3 pr-3 leading-body-xs font-normal lg:w-[38%]"
          >
            Project
          </th>
          <th
            role="columnheader"
            scope="col"
            className="w-1/5 py-3 pr-3 leading-body-xs font-normal"
          >
            Status
          </th>
          <th
            role="columnheader"
            scope="col"
            className="w-1/5 py-3 pr-3 leading-body-xs font-normal lg:w-[26%]"
          >
            Last successful update
          </th>
          <th role="columnheader" scope="col" className="h-11 font-normal">
            <span className="sr-only">Action</span>
          </th>
        </tr>
      </thead>
      <tbody role="rowgroup" className="block md:table-row-group">
        {rows.map(({ project, action }) => (
          <tr
            key={project.id}
            role="row"
            className="grid grid-cols-[minmax(0,1fr)_auto] gap-x-3 gap-y-2 border-0 border-t border-solid border-border py-4 md:table-row md:p-0 lg:h-project-list-row"
          >
            <th
              role="rowheader"
              scope="row"
              className="col-span-2 block leading-body-sm font-medium wrap-anywhere md:table-cell md:py-6 md:pr-3 lg:pr-5"
            >
              {project.name}
              {project.kind === "available" && (
                <p className="m-0 mt-1 text-body-xs leading-body-xs font-normal text-muted-foreground">
                  {project.purpose}
                </p>
              )}
            </th>
            <td
              role="cell"
              className="block text-body-xs leading-body-xs md:table-cell md:py-6 md:pr-3 lg:pr-5"
            >
              <span
                className={
                  project.status === "DELETE_FAILED" ||
                  project.status === "NEEDS_REVIEW"
                    ? "text-destructive"
                    : project.status === "AWAITING_APPROVAL"
                      ? "text-foreground"
                      : "text-muted-foreground"
                }
              >
                <span
                  aria-hidden="true"
                  className="mr-2 inline-block size-1.5 rounded-full bg-current align-middle"
                />
                {statusLabels[project.status] ??
                  project.status.replaceAll("_", " ")}
                {project.status === "DELETING" && (
                  <span className="mt-1 block text-muted-foreground">
                    Cleanup in progress
                  </span>
                )}
              </span>
            </td>
            <td
              role="cell"
              className="block text-body-xs leading-body-xs text-muted-foreground empty:hidden md:table-cell md:py-6 md:pr-3 md:empty:table-cell lg:pr-5"
            >
              {project.kind === "available" && (
                <>
                  <span className="md:hidden">Last update · </span>
                  {lastUpdate(project.lastSuccessAt)}
                </>
              )}
            </td>
            <td
              role="cell"
              className="col-start-2 row-span-2 row-start-2 block self-center text-right empty:hidden md:table-cell md:py-6 md:empty:table-cell"
            >
              {action?.kind === "link" ? (
                <Link
                  href={action.href}
                  className={actionLink}
                  onNavigate={
                    action.analysis
                      ? () => clearResumedCreation(project.id)
                      : undefined
                  }
                >
                  {action.label}
                  <ProjectLinkProgress />
                </Link>
              ) : action?.kind === "start" ? (
                <Button
                  variant="ghost"
                  size="sm"
                  disabled={starting}
                  onClick={() => startAnalysis(project.id)}
                >
                  Start analysis
                </Button>
              ) : null}
            </td>
          </tr>
        ))}
      </tbody>
    </Table>
  );
}
