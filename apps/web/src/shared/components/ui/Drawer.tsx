import type { ComponentProps } from "react";
import { classes } from "./classNames";
import { Dialog } from "./Dialog";

type DrawerProps = Pick<
  ComponentProps<typeof Dialog>,
  | "open"
  | "title"
  | "description"
  | "onOpenChange"
  | "onExitComplete"
  | "children"
  | "className"
> & { variant?: "full" | "record" };

export function Drawer({ className, variant = "full", ...props }: DrawerProps) {
  return (
    <Dialog
      {...props}
      placement="drawer"
      drawerVariant={variant}
      dismissOnOutsideClick={variant === "full"}
      preservePageWidth={variant === "full"}
      className={classes("rounded-none", className)}
    />
  );
}
