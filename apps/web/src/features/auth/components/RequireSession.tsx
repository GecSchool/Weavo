"use client";

import { useRouter } from "next/navigation";
import { useEffect, type ReactNode } from "react";
import { LoadingPlaceholder } from "@/shared/components/LoadingPlaceholder";
import { Skeleton } from "@/shared/components/ui/Skeleton";
import { Button } from "@/shared/components/ui/Button";
import { classes } from "@/shared/components/ui/classNames";
import { useSessionState, useAuthRuntime } from "../model/AuthProvider";
import { useSignInMotion } from "../model/signInMotion";

export function RequireSession({
  children,
  checkingFallback,
}: {
  children: ReactNode;
  checkingFallback?: ReactNode;
}) {
  const state = useSessionState();
  const { session } = useAuthRuntime();
  const router = useRouter();
  const motion = useSignInMotion();

  useEffect(() => {
    if (state === "signedOut" || state === "sessionLost") {
      const { pathname, search } = window.location;
      const next = encodeURIComponent(pathname + search);
      router.replace(`/login?next=${next}`);
    }
  }, [router, state]);

  if (state === "signedIn") {
    return (
      <div
        className={classes(
          "contents",
          motion?.active && "motion-safe:animate-sign-in-destination",
        )}
        onAnimationEnd={(event) => {
          if (
            event.animationName === "content-enter" &&
            event.target instanceof HTMLElement &&
            event.target.tagName === "MAIN"
          ) {
            motion?.setDestination(null);
          }
        }}
      >
        {children}
      </div>
    );
  }
  if (state === "checking" && checkingFallback) {
    return checkingFallback;
  }
  if (state === "unavailable") {
    return (
      <main className="grid justify-items-start gap-4 p-6 font-ui">
        <p role="alert" className="m-0">
          We couldn’t restore your session.
        </p>
        <Button onClick={() => void session.restore()}>
          Retry session check
        </Button>
      </main>
    );
  }
  return (
    <main className="mx-auto w-full max-w-project-list px-6 py-8">
      <LoadingPlaceholder label="Checking your session…">
        <div className="grid gap-4">
          <Skeleton className="h-8 w-1/3" />
          <Skeleton className="h-4 w-2/3" />
        </div>
      </LoadingPlaceholder>
    </main>
  );
}
