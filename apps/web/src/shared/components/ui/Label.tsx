import type { ComponentProps } from "react";
import { classes } from "./classNames";

const styles = {
  label: "text-foreground text-label-sm font-ui",
};

export function Label({ className, ...props }: ComponentProps<"label">) {
  return <label className={classes(styles.label, className)} {...props} />;
}
