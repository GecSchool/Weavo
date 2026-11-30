import { Skeleton } from "@/shared/components/ui/Skeleton";
import { heading, muted, sourceReviewIntro } from "./reviewStyles";
import { AnalysisSourceRowLayout } from "./AnalysisSourceRowLayout";

export function AnalysisSourcesPending({
  sourceKeys = ["pending-1", "pending-2"],
}: {
  sourceKeys?: string[];
}) {
  return (
    <section className="grid gap-6" aria-busy="true">
      <div className="grid gap-2">
        <h2 className={heading}>Sources</h2>
        <p className={muted}>{sourceReviewIntro}</p>
      </div>
      <div>
        {sourceKeys.map((key) => (
          <AnalysisSourceRowLayout
            key={key}
            hidden
            label={<Skeleton className="h-5 w-48 max-w-full" />}
            status={<Skeleton className="h-4 w-20 max-w-full" />}
            actions={<Skeleton className="h-(--size-control-sm) w-24" />}
          />
        ))}
      </div>
    </section>
  );
}
