import type { ComponentProps } from "react";
import { classes } from "./classNames";

export type SkeletonAnimation = "pulse" | "shimmer";
type SkeletonVariant = "block" | "text";

const styles = {
  base: "[min-height:var(--size-skeleton-min-height)] rounded-md bg-skeleton",
  text: "h-[1em] min-h-0! max-w-full",
  pulse: "motion-safe:animate-skeleton-pulse",
  shimmer: "motion-safe:skeleton-shimmer",
};

export function Skeleton({
  animation = "pulse",
  variant = "block",
  className,
  ...props
}: ComponentProps<"div"> & {
  animation?: SkeletonAnimation;
  variant?: SkeletonVariant;
}) {
  return (
    <div
      aria-hidden="true"
      className={classes(
        styles.base,
        styles[animation],
        variant === "text" && styles.text,
        className,
      )}
      {...props}
    />
  );
}
