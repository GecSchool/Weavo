"use client";

import Link from "next/link";
import { useSessionState } from "@/features/auth/model/AuthProvider";
import { buttonClasses } from "@/shared/components/ui/Button";

export function LandingActions() {
  const state = useSessionState();
  if (state === "signedIn") {
    return (
      <Link
        href="/projects"
        className={buttonClasses({ size: "lg", className: "no-underline" })}
      >
        Open projects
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
