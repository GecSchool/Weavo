import {
  muted,
  pageTitle,
  sectionTitle,
  divider,
} from "@/shared/components/workspaceStyles";
import { Button } from "@/shared/components/ui/Button";
import { BackToDashboard } from "./BackToDashboard";
import { Metrics } from "./Metrics";
import { SourceCollectionHistory } from "./SourceCollectionHistory";
import { DashboardTextSkeleton } from "./skeletons/DashboardTextSkeleton";

export function SourceCollectionPending({ projectId }: { projectId?: string }) {
  return (
    <div className="grid gap-8">
      <BackToDashboard projectId={projectId} />
      <header className="grid gap-2">
        <p className={muted}>Dashboard / Source detail</p>
        <h1 className={pageTitle}>Source details</h1>
      </header>
      <p className="sr-only" role="status">
        Loading source details…
      </p>
      <section
        aria-label="Source overview"
        className="grid justify-items-start gap-3"
      >
        <div className="text-body-xs">
          <DashboardTextSkeleton size="medium" />
        </div>
        <div className="text-body-sm">
          <DashboardTextSkeleton size="wide" />
        </div>
        <div className="flex flex-wrap gap-2">
          <Button variant="outline" disabled>
            Review source settings
          </Button>
          <Button variant="outline" disabled>
            Review source removal
          </Button>
        </div>
      </section>
      <section
        className={`${divider} grid gap-4 pt-6`}
        aria-label="Latest collection"
      >
        <h2 className={sectionTitle}>Latest collection</h2>
        <Metrics
          values={[
            [
              "List items found",
              <DashboardTextSkeleton key="listed" size="compact" />,
            ],
            [
              "Successful extractions",
              <DashboardTextSkeleton key="extracted" size="compact" />,
            ],
            [
              "Last successful collection",
              <DashboardTextSkeleton key="last" size="long" />,
            ],
          ]}
        />
      </section>
      <SourceCollectionHistory history={[]} loading />
    </div>
  );
}
