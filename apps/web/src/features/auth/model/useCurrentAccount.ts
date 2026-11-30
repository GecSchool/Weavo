"use client";

import { useQuery } from "@tanstack/react-query";
import { useSessionState, useAuthRuntime } from "./AuthProvider";

import { currentAccountOptions } from "./accountQueries";

export function useCurrentAccount(enabled = true) {
  const state = useSessionState();
  const { account } = useAuthRuntime();
  return useQuery({
    ...currentAccountOptions(account),
    enabled: state === "signedIn" && enabled,
  });
}
