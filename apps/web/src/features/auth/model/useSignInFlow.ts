import { useRouter } from "next/navigation";
import { useEffect } from "react";
import { useSessionState, useAuthRuntime } from "../model/AuthProvider";
import { useSignIn } from "../model/useSignIn";
export function useSignInFlow(next: string) {
  const state = useSessionState();
  const { session } = useAuthRuntime();
  const signIn = useSignIn();
  const router = useRouter();

  useEffect(() => {
    if (state === "signedIn") {
      router.replace(next);
    }
  }, [next, router, state]);

  return {
    state,
    signIn,
    retrySession: () => void session.restore(),
    submitDisabled:
      signIn.pending || state === "checking" || state === "signedIn",
  };
}
