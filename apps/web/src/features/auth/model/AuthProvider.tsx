"use client";

import { useEffect, type ReactNode } from "react";
import { useStore } from "zustand";
import { createServiceContext } from "@/shared/model/createServiceContext";
import type { AccountService } from "../types/account";
import type { AuthSession } from "./session";

type AuthRuntime = {
  session: AuthSession;
  account: Pick<AccountService, "getAccount">;
};

const { Provider, useService: useAuthRuntime } =
  createServiceContext<AuthRuntime>("Auth");

export { useAuthRuntime };

export function AuthProvider({
  value,
  children,
}: {
  value: AuthRuntime;
  children: ReactNode;
}) {
  useEffect(() => {
    void value.session.restore();
  }, [value.session]);

  return <Provider value={value}>{children}</Provider>;
}

export function useSessionState() {
  const { session } = useAuthRuntime();
  return useStore(session.store, (value) => value.state);
}
