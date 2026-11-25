"use client";

import { usePathname } from "next/navigation";
import { useEffect, useRef, type ReactNode } from "react";
import { Icon } from "./ui/Icon";

export function WorkspaceNavigation({
  navigation,
  footer,
}: {
  navigation?: ReactNode;
  footer?: ReactNode;
}) {
  const details = useRef<HTMLDetailsElement>(null);
  const summary = useRef<HTMLElement>(null);
  const pathname = usePathname();

  useEffect(() => {
    if (details.current) details.current.open = false;
  }, [pathname]);

  return (
    <details
      ref={details}
      className="group min-w-0 md:hidden"
      onKeyDown={(event) => {
        if (
          event.key !== "Escape" ||
          !details.current?.open ||
          event.defaultPrevented
        )
          return;
        details.current.open = false;
        summary.current?.focus();
        event.stopPropagation();
      }}
    >
      <summary
        ref={summary}
        aria-label="Workspace navigation"
        className="flex min-h-(--size-control-default) cursor-pointer list-none items-center gap-2 rounded-md px-2 text-label-sm whitespace-nowrap focus-visible:outline-2 [&::-webkit-details-marker]:hidden"
      >
        Menu
        <Icon
          name="chevron-down"
          size="sm"
          className="shrink-0 group-open:rotate-180"
        />
      </summary>
      <div className="absolute inset-x-0 top-full grid max-h-[calc(100dvh-var(--spacing-workspace-header))] gap-2 overflow-y-auto border-0 border-b border-solid border-border bg-secondary p-4 shadow-ui-popover">
        {navigation && (
          <nav aria-label="Workspace" className="grid gap-2">
            {navigation}
          </nav>
        )}
        {footer && <div>{footer}</div>}
      </div>
    </details>
  );
}
