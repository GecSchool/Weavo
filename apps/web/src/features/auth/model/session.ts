import { createStore } from "zustand/vanilla";
import { isHttpStatus } from "@/shared/model/apiFailure";
import { ApiError } from "@/shared/types/ApiError";
import {
  markSessionChange,
  readSessionVersion,
  withSessionLock,
} from "./sessionCoordination";
import { sessionChanged } from "../services/sessionFailure";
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

export function createSession(
  service: SessionService,
  clearQueries: () => void,
) {
  const store = createStore<{ state: SessionState }>(() => ({
    state: "checking",
  }));
  let tokens: SessionTokens | undefined;
  let sessionVersion: ReturnType<typeof readSessionVersion>;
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
      if (sessionVersion !== readSessionVersion()) {
        replaceSession(undefined, "sessionLost");
        return;
      }
      return { generation, accessToken: tokens.accessToken };
    }
  }

  async function readCurrentCsrf(
    version: ReturnType<typeof readSessionVersion>,
  ) {
    // Without shared storage, don't use another account's cookie to renew a tab.
    return version === undefined && tokens
      ? tokens.csrfToken
      : service.readCsrf();
  }

  function refresh() {
    if (!refreshInFlight) {
      const requestGeneration = generation;
      const previouslySignedIn = Boolean(tokens);
      let refreshRequested = false;
      refreshInFlight = (async () => {
        try {
          await withSessionLock(async () => {
            ticket();
            if (requestGeneration !== generation) {
              throw sessionChanged();
            }
            const version = readSessionVersion();
            const csrf = await readCurrentCsrf(version);
            refreshRequested = true;
            const refreshed = await service.refresh(csrf);
            if (
              requestGeneration !== generation ||
              version !== readSessionVersion()
            ) {
              throw sessionChanged();
            }
            sessionVersion = version;
            tokens = refreshed;
            publish("signedIn");
          });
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
      await withSessionLock(operation);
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
      return changeSession(async () => {
        const next = await service.login(credentials);
        sessionVersion = markSessionChange();
        replaceSession(next, "signedIn");
      });
    },
    logout() {
      return changeSession(async () => {
        if (tokens && !ticket()) {
          throw sessionChanged();
        }
        const csrf = await readCurrentCsrf(readSessionVersion());
        await service.logout(csrf);
        markSessionChange();
        replaceSession(undefined, "signedOut");
      });
    },
    forget() {
      replaceSession(undefined, "signedOut");
    },
  };
}

export type AuthSession = ReturnType<typeof createSession>;
