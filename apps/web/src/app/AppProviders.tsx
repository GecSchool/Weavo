"use client";

import { useState, type ReactNode } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { AuthProvider } from "@/features/auth/model/AuthProvider";
import { createSession, type AuthSession } from "@/features/auth/model/session";
import { createAccountService } from "@/features/auth/services/accountService";
import { authorizeClient } from "@/features/auth/services/authorizeClient";
import { createSessionService } from "@/features/auth/services/sessionService";
import { QueryProvider } from "@/shared/providers/QueryProvider";
import { createWeavoClients } from "@/shared/services/apiClients";

function AppServices({ children }: { children: ReactNode }) {
  const queries = useQueryClient();
  const [runtime] = useState(() => {
    const clients = createWeavoClients((client, service) =>
      authorizeClient(
        client,
        () => session,
        (path) => service !== "auth" || path === "/auth/v1/me",
      ),
    );
    const session: AuthSession = createSession(
      createSessionService(clients.auth),
      () => queries.clear(),
    );
    return {
      auth: { session, account: createAccountService(clients.auth) },
    };
  });
  return <AuthProvider value={runtime.auth}>{children}</AuthProvider>;
}

export function AppProviders({ children }: { children: ReactNode }) {
  return (
    <QueryProvider>
      <AppServices>{children}</AppServices>
    </QueryProvider>
  );
}
