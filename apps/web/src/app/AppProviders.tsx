"use client";

import { WebServicesProvider } from "@/features/webServices";
import { createProjectService } from "@/features/projects/services/projectService";
import { useState, type ReactNode } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { AuthProvider } from "@/features/auth/model/AuthProvider";
import { SignInMotionProvider } from "@/features/auth/model/signInMotion";
import { createSession, type AuthSession } from "@/features/auth/model/session";
import { createAccountService } from "@/features/auth/services/accountService";
import { authorizeClient } from "@/features/auth/services/authorizeClient";
import { createSessionService } from "@/features/auth/services/sessionService";
import { QueryProvider } from "@/shared/providers/QueryProvider";
import { createWeavoClient } from "@/shared/services/apiClients";

function AppServices({ children }: { children: ReactNode }) {
  const queries = useQueryClient();
  const [runtime] = useState(() => {
    const client = createWeavoClient((transport) =>
      authorizeClient(
        transport,
        () => session,
        (path) => !path?.startsWith("/auth/v1/") || path === "/auth/v1/me",
      ),
    );
    const session: AuthSession = createSession(
      createSessionService(client),
      () => queries.clear(),
    );
    return {
      services: {
        projects: createProjectService(client),
      },
      auth: { session, account: createAccountService(client) },
    };
  });
  return (
    <AuthProvider value={runtime.auth}>
      <WebServicesProvider value={runtime.services}>
        <SignInMotionProvider>{children}</SignInMotionProvider>
      </WebServicesProvider>
    </AuthProvider>
  );
}

export function AppProviders({ children }: { children: ReactNode }) {
  return (
    <QueryProvider>
      <AppServices>{children}</AppServices>
    </QueryProvider>
  );
}
