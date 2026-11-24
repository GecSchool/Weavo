"use client";

import { useQueryClient } from "@tanstack/react-query";
import {
  createContext,
  useContext,
  useEffect,
  useState,
  type ReactNode,
} from "react";
import { useStore } from "zustand";
import { createWeavoClients } from "@/shared/services/apiClients";
import { authorizeClient } from "../services/authorizeClient";
import { createAccountService } from "../services/accountService";
import { createSessionService } from "../services/sessionService";
import { createSession, type AuthSession } from "./session";

function createWebRuntime(clearQueries: () => void) {
  const clients = createWeavoClients((client, service) =>
    authorizeClient(
      client,
      () => session,
      (path) => service !== "auth" || path === "/auth/v1/me",
    ),
  );
  const session: AuthSession = createSession(
    createSessionService(clients.auth),
    clearQueries,
  );
  return { clients, session, account: createAccountService(clients.auth) };
}

const Runtime = createContext<ReturnType<typeof createWebRuntime> | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const queries = useQueryClient();
  const [runtime] = useState(() => createWebRuntime(() => queries.clear()));

  useEffect(() => {
    void runtime.session.restore();
  }, [runtime]);

  return <Runtime.Provider value={runtime}>{children}</Runtime.Provider>;
}

export function useWebRuntime() {
  const context = useContext(Runtime);
  if (!context) {
    throw new Error("AuthProvider is required.");
  }
  return context;
}

export function useSessionState() {
  const { session } = useWebRuntime();
  return useStore(session.store, (value) => value.state);
}
