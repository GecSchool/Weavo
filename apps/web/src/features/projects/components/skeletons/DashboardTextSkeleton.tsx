import {
  Skeleton,
  type SkeletonAnimation,
} from "@/shared/components/ui/Skeleton";

const widths = {
  compact: "w-6",
  short: "w-12",
  medium: "w-20",
  long: "w-36",
  wide: "w-44",
} as const;

export function DashboardTextSkeleton({
  size,
  animation,
}: {
  size: keyof typeof widths;
  animation?: SkeletonAnimation;
}) {
  return (
    <div className="flex h-[1lh] min-w-0 items-center" aria-hidden="true">
      <Skeleton animation={animation} variant="text" className={widths[size]} />
    </div>
  );
}
