import Link from "next/link";
import type { ReactNode } from "react";
import { Logo } from "@/shared/components/ui/Logo";
import { classes } from "@/shared/components/ui/classNames";

type AuthShellProps = {
  title: string;
  description?: string;
  footer?: ReactNode;
  beforeHeading?: ReactNode;
  motionKey?: string;
  centered?: boolean;
  children: ReactNode;
};

export function AuthShell({
  title,
  description,
  footer,
  beforeHeading,
  motionKey,
  centered = false,
  children,
}: AuthShellProps) {
  return (
    <main
      className={`relative min-h-dvh bg-background px-6 font-ui text-foreground ${centered ? "grid place-items-center py-8 text-center" : "pb-8 pt-auth-top"}`}
    >
      <Link
        href="/"
        className="absolute left-6 top-8 no-underline sm:left-auth-brand-x sm:top-auth-brand-y"
      >
        <Logo size="compact" />
      </Link>
      <div className="relative mx-auto w-full max-w-auth-form">
        <div
          key={motionKey}
          className={classes(
            "grid gap-6",
            motionKey && "motion-safe:animate-content-enter",
          )}
        >
          <div className="grid gap-2">
            {beforeHeading}
            <h1 className="m-0 text-auth-heading">{title}</h1>
            {description && (
              <p className="m-0 text-body-sm leading-body-sm text-muted-foreground">
                {description}
              </p>
            )}
          </div>
          {children}
        </div>
        {footer && (
          <div className="mt-7 text-body-sm leading-body-sm text-muted-foreground">
            {footer}
          </div>
        )}
      </div>
    </main>
  );
}
