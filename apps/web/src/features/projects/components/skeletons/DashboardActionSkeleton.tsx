import type { SkeletonAnimation } from "@/shared/components/ui/Skeleton";
import { compactTextLink } from "../collectionStyles";
import { DashboardTextSkeleton } from "./DashboardTextSkeleton";

export function DashboardActionSkeleton({
  wide = false,
  animation,
}: {
  wide?: boolean;
  animation?: SkeletonAnimation;
}) {
  return (
    <div
      className={`${compactTextLink} pointer-events-none justify-self-start`}
      aria-hidden="true"
    >
      <DashboardTextSkeleton
        size={wide ? "medium" : "short"}
        animation={animation}
      />
    </div>
  );
}
