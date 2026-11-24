import { createStore } from "zustand/vanilla";
import { isHttpStatus } from "@/shared/model/apiFailure";
import { ApiError } from "@/shared/types/ApiError";
import type {
  Credentials,
  SessionService,
  SessionState,
  SessionTicket,
  SessionTokens,
} from "../types/session";

function isDefinitiveSessionFailure(error: unknown) {
  return isHttpStatus(error, 401, 403);
}

function isUncertainRefresh(error: unknown) {
  return (
    error instanceof ApiError &&
    (error.kind === "timeout" ||
      error.kind === "network" ||
      error.status === 408 ||
      error.code === "INVALID_SESSION_RESPONSE")
  );
}

export function sessionChanged() {
  return new ApiError({
    kind: "canceled",
    code: "SESSION_CHANGED",
    message: "The original session is no longer available.",
    retryable: false,
  });
}

export function createSession(
  service: SessionService,
  clearQueries: () => void,
) {
  const store = createStore<{ state: SessionState }>(() => ({
    state: "checking",
  }));
  let tokens: SessionTokens | undefined;
  let generation = 0;
  let refreshInFlight: Promise<void> | undefined;
  let sessionChangeInFlight: Promise<void> | undefined;

  function publish(state: SessionState) {
    store.setState({ state });
  }

  function replaceSession(
    next: SessionTokens | undefined,
    state: SessionState,
  ) {
    generation += 1;
    tokens = next;
    clearQueries();
    publish(state);
  }

  function ticket(): SessionTicket | undefined {
    if (tokens) {
      return { generation, accessToken: tokens.accessToken };
    }
  }

  function refresh() {
    if (!refreshInFlight) {
      const requestGeneration = generation;
      const previouslySignedIn = Boolean(tokens);
      let refreshRequested = false;
      refreshInFlight = (async () => {
        try {
          const csrf = tokens?.csrfToken ?? (await service.readCsrf());
          refreshRequested = true;
          const refreshed = await service.refresh(csrf);
          if (requestGeneration !== generation) {
            throw sessionChanged();
          }
          tokens = refreshed;
          publish("signedIn");
        } catch (error) {
          if (requestGeneration !== generation) {
            throw error;
          }
          if (isDefinitiveSessionFailure(error)) {
            replaceSession(
              undefined,
              refreshRequested || previouslySignedIn
                ? "sessionLost"
                : "signedOut",
            );
          } else if (refreshRequested && isUncertainRefresh(error)) {
            replaceSession(undefined, "sessionLost");
          } else {
            replaceSession(undefined, "unavailable");
          }
          throw error;
        }
      })().finally(() => {
        refreshInFlight = undefined;
      });
    }
    return refreshInFlight;
  }

  function changeSession(operation: () => Promise<void>) {
    if (sessionChangeInFlight) {
      return Promise.reject(sessionChanged());
    }

    sessionChangeInFlight = (async () => {
      await refreshInFlight?.catch(() => undefined);
      await operation();
    })().finally(() => {
      sessionChangeInFlight = undefined;
    });
    return sessionChangeInFlight;
  }

  return {
    store,
    ticket,
    rejectAccess(rejected: SessionTicket) {
      if (
        !sessionChangeInFlight &&
        rejected.generation === generation &&
        rejected.accessToken === tokens?.accessToken
      ) {
        replaceSession(undefined, "sessionLost");
      }
    },
    async restore() {
      const { state } = store.getState();
      if (
        !sessionChangeInFlight &&
        (state === "checking" || state === "unavailable")
      ) {
        publish("checking");
        await refresh().catch(() => undefined);
      }
    },
    async renew(previous: SessionTicket) {
      if (
        sessionChangeInFlight ||
        previous.generation !== generation ||
        !tokens
      ) {
        throw sessionChanged();
      }
      if (tokens.accessToken === previous.accessToken) {
        await refresh();
      }
      const current = ticket();
      if (
        sessionChangeInFlight ||
        !current ||
        current.generation !== previous.generation
      ) {
        throw sessionChanged();
      }
      return current;
    },
    login(credentials: Credentials) {
      return changeSession(async () =>
        replaceSession(await service.login(credentials), "signedIn"),
      );
    },
    logout() {
      return changeSession(async () => {
        const csrf = tokens?.csrfToken ?? (await service.readCsrf());
        await service.logout(csrf);
        replaceSession(undefined, "signedOut");
      });
    },
    forget() {
      replaceSession(undefined, "signedOut");
    },
  };
}

export type AuthSession = ReturnType<typeof createSession>;
