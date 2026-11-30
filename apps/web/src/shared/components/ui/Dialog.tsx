"use client";

import { useId, useRef, type MouseEvent, type ReactNode } from "react";
import { IconButton } from "./IconButton";
import { classes } from "./classNames";
import { useDialogExit } from "@/shared/model/useDialogExit";
import { useModalDialog } from "@/shared/model/useModalDialog";

const styles = {
  dialog: "fixed flex-col bg-background text-foreground [&[open]]:flex font-ui",
  centered:
    "[width:min(var(--size-dialog-max-width),_calc(100%_-_var(--size-dialog-viewport-inset)))] [max-height:calc(100%_-_var(--size-dialog-viewport-inset))] m-auto p-6 [border:var(--border-width-ui)_solid_var(--color-border)] rounded-md [box-shadow:var(--shadow-ui-dialog)] backdrop:bg-black-53 [min-height:var(--size-dialog-min-height)]",
  drawer:
    "inset-y-0 right-0 left-auto m-0 box-border h-dvh max-h-dvh max-w-full overflow-y-auto overscroll-contain border-0 border-l border-solid border-border p-6 backdrop:bg-transparent sm:p-8",
  drawers: {
    rule: "w-rule-drawer shadow-ui-drawer",
    record:
      "w-record-drawer md:top-workspace-header md:h-[calc(100dvh-var(--spacing-workspace-header))]",
    full: "w-record-drawer",
  },
  dialogTitle: "mt-0 mr-8 mb-0 ml-0 text-title-lg",
  dialogDescription: "mt-3 mx-0 mb-0 text-muted-foreground text-body-sm",
  close: "absolute top-3 right-3 text-[length:var(--text-showcase-icon)]",
  drawerClose: "absolute top-6 right-6 sm:top-8 sm:right-8",
  actions: "flex flex-wrap justify-end gap-2 mt-auto pt-8",
  flat: "backdrop:bg-dialog-scrim [box-shadow:none]",
};

function isOutsideDialog(event: MouseEvent<HTMLDialogElement>) {
  if (event.target !== event.currentTarget) return false;
  const { left, right, top, bottom } =
    event.currentTarget.getBoundingClientRect();
  return (
    event.clientX < left ||
    event.clientX > right ||
    event.clientY < top ||
    event.clientY > bottom
  );
}

type DialogProps = {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onExitComplete?: () => void;
  title: string;
  description?: string;
  children?: ReactNode;
  actions?: ReactNode;
  kind?: "dialog" | "alertdialog";
  placement?: "centered" | "drawer";
  dismissOnOutsideClick?: boolean;
  preservePageWidth?: boolean;
  drawerVariant?: keyof typeof styles.drawers;
  appearance?: "default" | "flat";
  className?: string;
};
export function Dialog({
  open,
  onOpenChange,
  onExitComplete,
  title,
  description,
  children,
  actions,
  kind = "dialog",
  placement = "centered",
  dismissOnOutsideClick = false,
  preservePageWidth = false,
  drawerVariant = "rule",
  appearance = "default",
  className,
}: DialogProps) {
  const ref = useModalDialog(open, preservePageWidth);
  useDialogExit(ref, open, onExitComplete);
  const pointerStartedOutside = useRef(false);
  const titleId = useId();
  const descriptionId = useId();
  return (
    <dialog
      ref={ref}
      role={kind}
      data-placement={placement}
      data-preserve-page-width={preservePageWidth || undefined}
      aria-labelledby={titleId}
      aria-describedby={description ? descriptionId : undefined}
      className={classes(
        "ui-dialog",
        styles.dialog,
        styles[placement],
        placement === "drawer" && styles.drawers[drawerVariant],
        appearance === "flat" && styles.flat,
        className,
      )}
      onPointerDown={
        dismissOnOutsideClick
          ? (event) => {
              pointerStartedOutside.current =
                event.button === 0 && isOutsideDialog(event);
            }
          : undefined
      }
      onClick={
        dismissOnOutsideClick
          ? (event) => {
              const shouldClose =
                pointerStartedOutside.current && isOutsideDialog(event);
              pointerStartedOutside.current = false;
              if (open && shouldClose) onOpenChange(false);
            }
          : undefined
      }
      onCancel={(event) => {
        event.preventDefault();
        onOpenChange(false);
      }}
      onClose={(event) => {
        if (open && !event.currentTarget.open) onOpenChange(false);
      }}
    >
      <h2
        id={titleId}
        className={
          placement === "drawer"
            ? "my-0 mr-10 flex min-h-size-control-default items-center text-title-lg"
            : styles.dialogTitle
        }
      >
        {title}
      </h2>
      {description && (
        <p id={descriptionId} className={styles.dialogDescription}>
          {description}
        </p>
      )}
      {kind === "dialog" && (
        <IconButton
          variant={
            placement === "drawer" && drawerVariant === "rule"
              ? "outline"
              : "ghost"
          }
          className={placement === "drawer" ? styles.drawerClose : styles.close}
          icon="close"
          label="Close"
          onClick={() => onOpenChange(false)}
        />
      )}
      {children}
      {actions && <div className={styles.actions}>{actions}</div>}
    </dialog>
  );
}
export function AlertDialog(props: Omit<DialogProps, "kind">) {
  return <Dialog {...props} kind="alertdialog" />;
}
