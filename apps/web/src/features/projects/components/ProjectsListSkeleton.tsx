import { Skeleton } from "@/shared/components/ui/Skeleton";

export function ProjectsListSkeleton() {
  const columns = "md:grid-cols-[38%_20%_26%_minmax(0,1fr)] md:items-center";
  return (
    <div role="status">
      <p className="m-0 mb-6 text-body-sm text-muted-foreground">
        Loading projects…
      </p>
      <div aria-hidden="true">
        <div className="hidden h-11 grid-cols-[33%_32%_35%] items-center md:grid">
          <Skeleton className="h-3 w-16 min-h-0!" />
          <Skeleton className="h-3 w-14 min-h-0!" />
          <Skeleton className="h-3 w-32 max-w-full min-h-0!" />
        </div>
        {Array.from({ length: 4 }, (_, row) => (
          <div
            key={row}
            className={`grid grid-cols-[minmax(0,1fr)_auto] gap-x-3 gap-y-2 border-0 border-t border-solid border-border py-4 md:h-project-list-row md:gap-0 md:p-0 ${columns}`}
          >
            <div className="col-span-2 grid gap-2 md:col-span-1">
              <Skeleton className="h-3.5 w-1/2 min-h-0!" />
              <Skeleton className="h-3 w-3/4 min-h-0!" />
            </div>
            <Skeleton className="h-3 w-1/2 min-h-0!" />
            <Skeleton className="col-start-1 row-start-3 h-3 w-1/2 min-h-0! md:col-auto md:row-auto" />
            <Skeleton className="col-start-2 row-span-2 row-start-2 h-3 w-16 self-center min-h-0! md:col-auto md:row-auto" />
          </div>
        ))}
      </div>
    </div>
  );
}
