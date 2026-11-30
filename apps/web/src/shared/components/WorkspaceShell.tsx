import type { WorkspaceNavigate } from "@/shared/types/WorkspaceNavigation";
import Link from "next/link";
import type { ReactNode } from "react";
import { Logo } from "./ui/Logo";
import { WorkspaceNavigation } from "./WorkspaceNavigation";

type WorkspaceShellProps = {
  title?: string;
  headerAction?: string;
  mobileHeader?: ReactNode;
  navigationIntro?: ReactNode;
  navigation?: ReactNode;
  footer?: ReactNode;
  onNavigate?: WorkspaceNavigate;
  loading?: boolean;
  children: ReactNode;
};

export function WorkspaceShell({
  title,
  headerAction,
  mobileHeader,
  navigationIntro,
  navigation,
  footer,
  onNavigate,
  loading,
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
        {(navigationIntro || navigation) && (
          <div className="hidden min-w-0 gap-6 md:grid">
            {navigationIntro}
            {navigation && (
              <nav aria-label="Workspace" className="grid gap-2">
                {navigation}
              </nav>
            )}
          </div>
        )}
        {footer && <div className="hidden md:mt-auto md:block">{footer}</div>}
      </aside>
      <div className="min-w-0">
        <header className="flex min-h-12 items-center gap-4 border-0 border-b border-solid border-border px-6 text-body-sm-relaxed md:min-h-workspace-header lg:px-workspace-inset">
          {mobileHeader && (
            <div className="min-w-0 flex-1 md:hidden">{mobileHeader}</div>
          )}
          {title && (
            <span
              className={`min-w-0 flex-1 truncate text-muted-foreground ${mobileHeader ? "hidden md:block" : ""}`}
              title={title}
            >
              {title}
            </span>
          )}
          {headerAction && (
            <span
              className={`ml-auto min-w-0 max-w-1/3 truncate ${mobileHeader ? "hidden md:block" : ""}`}
              title={headerAction}
            >
              {headerAction}
            </span>
          )}
        </header>
        <main
          data-page-loading={loading || undefined}
          className="px-6 py-8 lg:px-workspace-inset lg:py-auth-back"
        >
          {children}
        </main>
      </div>
    </div>
  );
}
