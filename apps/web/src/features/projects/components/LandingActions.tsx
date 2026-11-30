"use client";

import Link from "next/link";
import { useSessionState } from "@/features/auth/model/AuthProvider";
import { LoadingPlaceholder } from "@/shared/components/LoadingPlaceholder";
import { Skeleton } from "@/shared/components/ui/Skeleton";
import { buttonClasses } from "@/shared/components/ui/Button";
import { workspaceHomeHref } from "@/shared/model/workspaceLinks";

export function LandingActions() {
  const state = useSessionState();
  if (state === "checking") {
    return (
      <LoadingPlaceholder label="Checking your session…">
        <div className="flex justify-center gap-3">
          <Skeleton className="h-10 w-36" />
          <Skeleton className="h-10 w-24" />
        </div>
      </LoadingPlaceholder>
    );
  }
  if (state === "signedIn") {
    return (
      <Link
        href={workspaceHomeHref}
        className={buttonClasses({ size: "lg", className: "no-underline" })}
      >
        Open dashboard
      </Link>
    );
  }

  return (
    <div className="flex flex-wrap justify-center gap-3">
      <Link
        href="/signup"
        className={buttonClasses({ size: "lg", className: "no-underline" })}
      >
        Create an account
      </Link>
      <Link
        href="/login"
        className={buttonClasses({
          size: "lg",
          variant: "outline",
          className: "no-underline",
        })}
      >
        Sign in
      </Link>
    </div>
  );
}
