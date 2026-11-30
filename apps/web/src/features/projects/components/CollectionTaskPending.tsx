import { Skeleton } from "@/shared/components/ui/Skeleton";
import {
  muted,
  pageTitle,
  sectionTitle,
} from "@/shared/components/workspaceStyles";
import { BackToDashboard } from "./BackToDashboard";
import { CollectionSourceResultRow } from "./CollectionSourceResultRow";
import { DashboardTextSkeleton } from "./skeletons/DashboardTextSkeleton";

export function CollectionTaskPending({ projectId }: { projectId?: string }) {
  return (
    <div className="grid gap-8">
      <header className="grid gap-2">
        <p className={muted}>Dashboard / Collection task</p>
        <h1 className={pageTitle}>Collection task</h1>
        <p className={muted}>Review the latest source-level outcome.</p>
      </header>
      <p className="sr-only" role="status">
        Loading task…
      </p>
      <section className="grid gap-3" aria-label="Task status">
        <h2 className={sectionTitle}>Task status</h2>
        <div className="text-body-xs">
          <DashboardTextSkeleton size="medium" />
        </div>
        <div className="text-body-sm">
          <DashboardTextSkeleton size="wide" />
        </div>
        <p className="m-0 text-body-xs text-muted-foreground">
          Manual requests do not change the regular source schedule.
        </p>
      </section>
      <section className="grid gap-3" aria-label="Source results">
        <h2 className={sectionTitle}>Source results</h2>
        <p className={muted}>Results appear as each source finishes.</p>
        <div aria-hidden="true">
          {[0, 1].map((row) => (
            <CollectionSourceResultRow
              key={row}
              detail={
                <div className="text-body-sm">
                  <DashboardTextSkeleton size="wide" />
                </div>
              }
              status={
                <div className="text-body-sm">
                  <Skeleton className="w-20" />
                </div>
              }
            />
          ))}
        </div>
      </section>
      <BackToDashboard projectId={projectId} appearance="button" />
    </div>
  );
}
