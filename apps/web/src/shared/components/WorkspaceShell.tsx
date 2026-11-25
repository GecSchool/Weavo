import Link from "next/link";
import type { ReactNode } from "react";
import { Logo } from "./ui/Logo";
import { WorkspaceNavigation } from "./WorkspaceNavigation";

type WorkspaceShellProps = {
  title: string;
  headerAction?: string;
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
      <aside className="relative z-10 flex flex-col gap-6 bg-secondary px-4 py-2 md:sticky md:top-0 md:h-dvh md:overflow-y-auto md:pt-8 md:pb-workspace-sidebar-footer">
        <div className="flex min-h-(--size-control-lg) items-center justify-between gap-3">
          <Link
            href="/"
            onNavigate={onNavigate}
            className="w-fit shrink-0 no-underline"
          >
            <Logo size="compact" />
          </Link>
          {(navigation || footer) && (
            <WorkspaceNavigation navigation={navigation} footer={footer} />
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
        <header className="flex min-h-12 items-center gap-4 border-0 border-b border-solid border-border px-6 text-body-sm-relaxed md:min-h-workspace-header lg:px-workspace-inset">
          <span
            className="min-w-0 flex-1 truncate text-muted-foreground"
            title={title}
          >
            {title}
          </span>
          {headerAction && (
            <span className="min-w-0 max-w-1/3 truncate" title={headerAction}>
              {headerAction}
            </span>
          )}
        </header>
        <main className="px-6 py-8 lg:px-workspace-inset lg:py-auth-back">
          {children}
        </main>
      </div>
    </div>
  );
}
