"use client";

import { useId, useLayoutEffect, useRef, type ReactNode } from "react";
import { IconButton } from "./IconButton";
import { classes } from "./classNames";

const styles = {
  dialog:
    "fixed bg-background text-foreground [&[open]]:flex [&[open]]:flex-col font-ui",
  centered:
    "[width:min(var(--size-dialog-max-width),_calc(100%_-_var(--size-dialog-viewport-inset)))] [max-height:calc(100%_-_var(--size-dialog-viewport-inset))] m-auto p-6 [border:var(--border-width-ui)_solid_var(--color-border)] rounded-md [box-shadow:var(--shadow-ui-dialog)] backdrop:bg-black-53 [min-height:var(--size-dialog-min-height)]",
  drawer:
    "inset-y-0 right-0 left-auto m-0 box-border h-dvh max-h-dvh max-w-full overflow-y-auto overscroll-contain border-0 border-l border-solid border-border p-6 backdrop:bg-transparent sm:p-8",
  ruleDrawer: "w-rule-drawer shadow-ui-drawer",
  recordDrawer:
    "w-record-drawer md:top-workspace-header md:h-[calc(100dvh-var(--spacing-workspace-header))]",
  dialogTitle: "mt-0 mr-8 mb-0 ml-0 text-title-lg",
  dialogDescription: "mt-3 mx-0 mb-0 text-muted-foreground text-body-sm",
  close: "absolute top-3 right-3 text-[length:var(--text-showcase-icon)]",
  drawerClose: "absolute top-6 right-6 sm:top-8 sm:right-8",
  actions: "flex flex-wrap justify-end gap-2 mt-auto pt-8",
  flat: "backdrop:bg-dialog-scrim [box-shadow:none]",
};

type DialogProps = {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  title: string;
  description?: string;
  children?: ReactNode;
  actions?: ReactNode;
  kind?: "dialog" | "alertdialog";
  placement?: "centered" | "drawer";
  drawerVariant?: "rule" | "record";
  appearance?: "default" | "flat";
  className?: string;
};
export function Dialog({
  open,
  onOpenChange,
  title,
  description,
  children,
  actions,
  kind = "dialog",
  placement = "centered",
  drawerVariant = "rule",
  appearance = "default",
  className,
}: DialogProps) {
  const ref = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  const descriptionId = useId();
  useLayoutEffect(() => {
    const dialog = ref.current;
    if (!open || !dialog) return;

    const document = dialog.ownerDocument;
    const active = document.activeElement;
    const opener =
      active instanceof HTMLElement && active !== document.body
        ? active
        : undefined;
    const region = opener?.closest("section, main");
    if (!dialog.open) dialog.showModal();

    return () => {
      if (dialog.open) dialog.close();
      queueMicrotask(() => {
        if (dialog.open || document.activeElement !== document.body) return;
        if (opener?.isConnected) opener.focus({ preventScroll: true });
        if (document.activeElement !== document.body) return;

        const heading =
          region?.querySelector<HTMLElement>("h1, h2") ??
          document.querySelector<HTMLElement>("main h1");
        if (heading?.isConnected) {
          if (!heading.hasAttribute("tabindex")) heading.tabIndex = -1;
          heading.focus({ preventScroll: true });
        }
      });
    };
  }, [open]);
  return (
    <dialog
      ref={ref}
      role={kind}
      data-placement={placement}
      aria-labelledby={titleId}
      aria-describedby={description ? descriptionId : undefined}
      className={classes(
        "ui-dialog",
        styles.dialog,
        styles[placement],
        placement === "drawer" &&
          (drawerVariant === "record"
            ? styles.recordDrawer
            : styles.ruleDrawer),
        appearance === "flat" && styles.flat,
        className,
      )}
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
          variant={placement === "drawer" ? "outline" : "ghost"}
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
