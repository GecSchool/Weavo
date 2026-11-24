"use client";

import { useRouter } from "next/navigation";
import { useEffect, type ReactNode } from "react";
import { Button } from "@/shared/components/ui/Button";
import { useSessionState, useAuthRuntime } from "../model/AuthProvider";

export function RequireSession({ children }: { children: ReactNode }) {
  const state = useSessionState();
  const { session } = useAuthRuntime();
  const router = useRouter();

  useEffect(() => {
    if (state === "signedOut" || state === "sessionLost") {
      const { pathname, search } = window.location;
      const next = encodeURIComponent(pathname + search);
      router.replace(`/login?next=${next}`);
    }
  }, [router, state]);

  if (state === "signedIn") {
    return children;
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
    <p role="status" className="m-6 font-ui">
      Checking your session…
    </p>
  );
}
