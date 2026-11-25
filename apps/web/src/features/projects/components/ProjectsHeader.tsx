import Link from "next/link";
import type { ComponentProps } from "react";
import { buttonClasses } from "@/shared/components/ui/Button";
import { Logo } from "@/shared/components/ui/Logo";

export function ProjectsHeader({
  name,
  onNavigate,
}: {
  name?: string;
  onNavigate?: ComponentProps<typeof Link>["onNavigate"];
}) {
  return (
    <header className="flex min-h-workspace-header items-center justify-between gap-4 border-0 border-b border-solid border-border bg-background px-6 font-ui sm:px-workspace-inset">
      <Link href="/" onNavigate={onNavigate} className="shrink-0 no-underline">
        <Logo size="compact" />
      </Link>
      <Link
        href="/account/settings"
        onNavigate={onNavigate}
        className={buttonClasses({
          variant: "ghost",
          className: "min-w-0 no-underline",
        })}
        title={name}
      >
        <span className="truncate">{name || "Account settings"}</span>
      </Link>
    </header>
  );
}
