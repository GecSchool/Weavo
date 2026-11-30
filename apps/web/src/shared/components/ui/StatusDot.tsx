import type { ReactNode } from "react";
import { classes } from "./classNames";

export function StatusDot({
  children,
  className,
  size = "xs",
}: {
  children: ReactNode;
  className?: string;
  size?: "xs" | "sm";
}) {
  return (
    <span
      className={classes(
        "inline-flex items-center gap-2",
        size === "xs" ? "text-body-xs" : "text-body-sm",
        className,
      )}
    >
      <span
        aria-hidden="true"
        className="size-1.5 shrink-0 rounded-full bg-current"
      />
      {children}
    </span>
  );
}
