"use client";

import { useLayoutEffect, useRef } from "react";

export function useModalDialog(open: boolean, preservePageWidth = false) {
  const ref = useRef<HTMLDialogElement>(null);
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
    const root = document.documentElement;
    const gutterProperty = "--drawer-scrollbar-gutter";
    const previousGutter = root.style.getPropertyValue(gutterProperty);
    if (preservePageWidth) {
      const viewportWidth =
        document.defaultView?.innerWidth ?? root.clientWidth;
      const gutter = Math.max(0, viewportWidth - root.clientWidth);
      root.style.setProperty(gutterProperty, `${gutter}px`);
    }
    if (!dialog.open) dialog.showModal();

    return () => {
      if (dialog.open) dialog.close();
      if (preservePageWidth)
        root.style.setProperty(gutterProperty, previousGutter);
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
  }, [open, preservePageWidth]);
  return ref;
}
