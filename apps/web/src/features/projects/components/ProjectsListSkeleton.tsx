import { Skeleton } from "@/shared/components/ui/Skeleton";
import {
  ProjectsTableFrame,
  projectsTableAction,
  projectsTableName,
  projectsTableRow,
  projectsTableText,
} from "./ProjectsTableFrame";

export function ProjectsListSkeleton() {
  return (
    <div role="status">
      <p className="sr-only">Loading projects…</p>
      <div aria-hidden="true">
        <ProjectsTableFrame>
          {Array.from({ length: 4 }, (_, row) => (
            <tr key={row} className={projectsTableRow}>
              <td className={projectsTableName}>
                <div className="grid gap-1">
                  <Skeleton className="h-5 w-1/2 min-h-0!" />
                  <Skeleton className="h-4 w-3/4 min-h-0!" />
                </div>
              </td>
              <td className={projectsTableText}>
                <Skeleton className="h-4 w-1/2 min-h-0!" />
              </td>
              <td className={projectsTableText}>
                <Skeleton className="h-4 w-2/3 min-h-0!" />
              </td>
              <td className={projectsTableAction}>
                <Skeleton className="ml-auto h-8 w-20 max-w-full min-h-0!" />
              </td>
            </tr>
          ))}
        </ProjectsTableFrame>
      </div>
    </div>
  );
}
