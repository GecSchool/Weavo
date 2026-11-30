import { useRouter } from "next/navigation";
import { useEffect } from "react";
import { useSessionState, useAuthRuntime } from "./AuthProvider";
import { useSignInMotion } from "./signInMotion";
import { useSignIn } from "./useSignIn";

export function useSignInFlow(next: string) {
  const state = useSessionState();
  const { session } = useAuthRuntime();
  const signIn = useSignIn();
  const router = useRouter();
  const setMotionDestination = useSignInMotion()?.setDestination;
  const { pending, succeeded } = signIn;

  useEffect(() => {
    if (state !== "signedIn" || pending) {
      return;
    }
    if (
      succeeded &&
      !window.matchMedia?.("(prefers-reduced-motion: reduce)")?.matches
    ) {
      setMotionDestination?.(next.split("?", 1)[0]);
    }
    router.replace(next);
  }, [next, pending, router, setMotionDestination, state, succeeded]);

  return {
    state,
    signIn,
    retrySession: () => void session.restore(),
    submitDisabled:
      signIn.pending || state === "checking" || state === "signedIn",
  };
}
