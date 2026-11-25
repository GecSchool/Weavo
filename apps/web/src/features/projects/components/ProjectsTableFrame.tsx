import type { ReactNode } from "react";
import { Table } from "@/shared/components/ui/Table";

const columns = [
  { title: "Project", width: "md:w-2/5 lg:w-[38%]" },
  { title: "Status", width: "md:w-1/5" },
  { title: "Last successful update", width: "md:w-1/5 lg:w-[26%]" },
  { title: "Action", width: "md:w-1/5 lg:w-[16%]" },
] as const;

export const projectsTableRow =
  "grid grid-cols-[minmax(0,1fr)_auto] gap-x-3 gap-y-2 border-0 border-t border-solid border-border py-4 md:table-row md:p-0 lg:h-project-list-row";
export const projectsTableName =
  "col-span-2 block leading-body-sm font-medium wrap-anywhere md:table-cell md:py-6 md:pr-3 lg:pr-5";
export const projectsTableText =
  "block text-body-xs leading-body-xs md:table-cell md:py-6 md:pr-3 lg:pr-5";
export const projectsTableAction =
  "col-start-2 row-span-2 row-start-2 block self-center text-right empty:hidden md:table-cell md:py-6 md:empty:table-cell";

export function ProjectsTableFrame({ children }: { children: ReactNode }) {
  return (
    <Table
      variant="plain"
      containerProps={{ className: "overflow-visible" }}
      role="table"
      className="block md:table md:table-fixed"
    >
      <caption className="sr-only">Your projects</caption>
      <thead
        role="rowgroup"
        className="sr-only text-body-xs text-muted-foreground md:not-sr-only md:table-header-group"
      >
        <tr role="row">
          {columns.map(({ title, width }) => (
            <th
              key={title}
              role="columnheader"
              scope="col"
              className={`${width} h-11 py-3 pr-3 leading-body-xs font-normal`}
            >
              {title === "Action" ? (
                <span className="sr-only">{title}</span>
              ) : (
                title
              )}
            </th>
          ))}
        </tr>
      </thead>
      <tbody role="rowgroup" className="block md:table-row-group">
        {children}
      </tbody>
    </Table>
  );
}
