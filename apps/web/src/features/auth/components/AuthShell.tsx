import Link from "next/link";
import type { ReactNode } from "react";
import { Logo } from "@/shared/components/ui/Logo";

type AuthShellProps = {
  title: string;
  description?: string;
  footer?: ReactNode;
  beforeHeading?: ReactNode;
  centered?: boolean;
  variant?: "default" | "invalid";
  children: ReactNode;
};

export function AuthShell({
  title,
  description,
  footer,
  beforeHeading,
  centered = false,
  variant = "default",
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
          className={
            variant === "invalid" ? "grid gap-auth-invalid-gap" : "grid gap-6"
          }
        >
          <div className="grid gap-2">
            {beforeHeading}
            <h1 className="m-0 text-auth-heading leading-auth-heading font-semibold">
              {title}
            </h1>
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
