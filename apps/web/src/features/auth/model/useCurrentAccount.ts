"use client";

import { useQuery } from "@tanstack/react-query";
import { useSessionState, useWebRuntime } from "./AuthProvider";

export const accountKey = ["account", "me"] as const;

export function useCurrentAccount(enabled = true) {
  const state = useSessionState();
  const { account } = useWebRuntime();
  return useQuery({
    queryKey: accountKey,
    queryFn: ({ signal }) => account.getAccount(signal),
    enabled: state === "signedIn" && enabled,
    staleTime: 30_000,
  });
}
