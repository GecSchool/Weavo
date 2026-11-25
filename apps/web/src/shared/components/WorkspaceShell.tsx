import Link from "next/link";
import type { ReactNode } from "react";
import { Logo } from "./ui/Logo";

type WorkspaceShellProps = {
  title: string;
  headerAction?: ReactNode;
  navigation?: ReactNode;
  footer?: ReactNode;
  onNavigate?: (event: { preventDefault: () => void }) => void;
  children: ReactNode;
};

export function WorkspaceShell({
  title,
  headerAction,
  navigation,
  footer,
  onNavigate,
  children,
}: WorkspaceShellProps) {
  return (
    <div className="min-h-dvh bg-background font-ui text-foreground md:grid md:grid-cols-[var(--spacing-workspace-sidebar)_minmax(0,1fr)]">
      <aside className="flex flex-col gap-6 bg-secondary p-4 md:sticky md:top-0 md:h-dvh md:overflow-y-auto md:pt-8 md:pb-workspace-sidebar-footer">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <Link href="/" onNavigate={onNavigate} className="w-fit no-underline">
            <Logo size="compact" />
          </Link>
          {(navigation || footer) && (
            <details className="group w-full md:hidden">
              <summary className="w-fit cursor-pointer rounded-md px-2 py-1 text-label-sm focus-visible:outline-2">
                Workspace navigation
              </summary>
              {navigation && (
                <nav aria-label="Workspace" className="mt-2 grid gap-2">
                  {navigation}
                </nav>
              )}
              {footer && <div className="mt-2">{footer}</div>}
            </details>
          )}
        </div>
        {navigation && (
          <nav aria-label="Workspace" className="hidden gap-2 md:grid">
            {navigation}
          </nav>
        )}
        {footer && <div className="hidden md:mt-auto md:block">{footer}</div>}
      </aside>
      <div className="min-w-0">
        <header className="flex min-h-workspace-header items-center justify-between gap-4 border-0 border-b border-solid border-border px-6 text-body-sm-relaxed lg:px-workspace-inset">
          <span className="text-muted-foreground">{title}</span>
          {headerAction}
        </header>
        <main className="px-6 py-8 lg:px-workspace-inset lg:py-auth-back">
          {children}
        </main>
      </div>
    </div>
  );
}
