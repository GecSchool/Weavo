import { AxiosError, type InternalAxiosRequestConfig } from "axios";
import { afterEach, describe, expect, it, vi } from "vitest";
import { createApiClient } from "@/shared/services/apiClients";
import { ApiError } from "@/shared/types/ApiError";
import { createSession } from "../model/session";
import { signInDestination } from "../model/signInDestination";
import { authorizeClient } from "./authorizeClient";
import { createSessionService } from "./sessionService";

function respond(config: InternalAxiosRequestConfig, data: unknown) {
  return { data, config, status: 200, statusText: "OK", headers: {} };
}

describe("web session", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("restores credentials using the cookie and current CSRF before rotating", async () => {
    let currentCsrf = "first";
    const adapter = vi.fn(async (config: InternalAxiosRequestConfig) => {
      if (config.url === "/auth/v1/logout")
        return { ...respond(config, undefined), status: 204 };
      if (config.method === "get")
        return respond(config, { csrf_token: currentCsrf });
      currentCsrf = "rotated";
      return respond(config, {
        csrf_token: currentCsrf,
        access_token: "access",
      });
    });
    const clear = vi.fn();
    const auth = createApiClient({ adapter, withCredentials: true });
    const session = createSession(createSessionService(auth), clear);

    await session.restore();

    expect(adapter).toHaveBeenCalledTimes(2);
    expect(adapter.mock.calls.map(([config]) => config.url)).toEqual([
      "/auth/v1/csrf",
      "/auth/v1/refresh",
    ]);
    expect(adapter.mock.calls.every(([config]) => config.withCredentials)).toBe(
      true,
    );
    expect(adapter.mock.calls[1][0].headers.get("X-CSRF-Token")).toBe("first");
    expect(session.store.getState()).toEqual({ state: "signedIn" });
    expect(session.ticket()?.accessToken).toBe("access");
    expect(clear).not.toHaveBeenCalled();

    await session.logout();
    expect(adapter.mock.calls[2][0].url).toBe("/auth/v1/csrf");
    expect(adapter.mock.calls[3][0].url).toBe("/auth/v1/logout");
    expect(adapter.mock.calls[3][0].headers.get("X-CSRF-Token")).toBe(
      "rotated",
    );
    expect(session.store.getState()).toEqual({ state: "signedOut" });
    expect(session.ticket()).toBeUndefined();
    expect(clear).toHaveBeenCalledOnce();
  });

  it("does not clear the current session until logout confirms 204", async () => {
    let confirmed = false;
    const adapter = vi.fn(async (config: InternalAxiosRequestConfig) =>
      config.url === "/auth/v1/logout"
        ? { ...respond(config, undefined), status: confirmed ? 204 : 200 }
        : respond(config, { access_token: "access", csrf_token: "current" }),
    );
    const clear = vi.fn();
    const auth = createApiClient({ adapter, withCredentials: true });
    const session = createSession(createSessionService(auth), clear);
    await session.login({
      email: "owner@example.test",
      password: "test-password",
    });
    clear.mockClear();
    const ticket = session.ticket();

    await expect(session.logout()).rejects.toMatchObject({
      code: "INVALID_SESSION_RESPONSE",
    });
    expect(session.ticket()).toEqual(ticket);
    expect(session.store.getState().state).toBe("signedIn");
    expect(clear).not.toHaveBeenCalled();

    confirmed = true;
    await session.logout();
    expect(session.ticket()).toBeUndefined();
    expect(session.store.getState().state).toBe("signedOut");
    expect(clear).toHaveBeenCalledOnce();
    for (const [config] of adapter.mock.calls.slice(1)) {
      if (config.url === "/auth/v1/logout") {
        expect(config.headers.get("X-CSRF-Token")).toBe("current");
      }
      expect(config.withCredentials).toBe(true);
    }
  });

  it("serializes tab restores and uses the latest cookie for each renewal and logout", async () => {
    let queued = Promise.resolve();
    const request = vi.fn((_name: string, operation: () => Promise<void>) => {
      const done = queued.then(operation);
      queued = done.catch(() => undefined);
      return done;
    });
    vi.stubGlobal("navigator", { locks: { request } });
    let rotation = 0;
    const readCsrf = vi.fn(async () => `csrf-${rotation}`);
    const refresh = vi.fn(async (csrfToken: string) => {
      expect(csrfToken).toBe(`csrf-${rotation}`);
      rotation += 1;
      return {
        accessToken: `access-${rotation}`,
        csrfToken: `csrf-${rotation}`,
      };
    });
    const logout = vi.fn(async () => undefined);
    const service = { readCsrf, refresh, login: vi.fn(), logout };
    const firstTab = createSession(service, vi.fn());
    const secondTab = createSession(service, vi.fn());

    await Promise.all([firstTab.restore(), secondTab.restore()]);

    expect(request).toHaveBeenCalledTimes(2);
    expect(refresh.mock.calls).toEqual([["csrf-0"], ["csrf-1"]]);
    expect(firstTab.store.getState().state).toBe("signedIn");
    expect(secondTab.store.getState().state).toBe("signedIn");
    const firstTicket = firstTab.ticket()!;
    await expect(firstTab.renew(firstTicket)).resolves.toMatchObject({
      accessToken: "access-3",
    });
    expect(refresh).toHaveBeenLastCalledWith("csrf-2");

    await secondTab.logout();
    expect(logout).toHaveBeenCalledExactlyOnceWith("csrf-3");
    expect(firstTab.ticket()).toBeUndefined();
    expect(firstTab.store.getState().state).toBe("sessionLost");
  });

  it("cancels renewal in another tab after an account switch", async () => {
    const refresh = vi.fn();
    const readCsrf = vi.fn();
    const service = {
      login: async ({ email }: { email: string }) => ({
        accessToken: email,
        csrfToken: "csrf",
      }),
      readCsrf,
      refresh,
      logout: vi.fn(),
    };
    const clear = vi.fn();
    const firstTab = createSession(service, clear);
    const secondTab = createSession(service, vi.fn());

    await firstTab.login({ email: "first@example.test", password: "password" });
    const previous = firstTab.ticket()!;
    await secondTab.login({
      email: "second@example.test",
      password: "password",
    });

    await expect(firstTab.renew(previous)).rejects.toMatchObject({
      code: "SESSION_CHANGED",
    });
    expect(readCsrf).not.toHaveBeenCalled();
    expect(refresh).not.toHaveBeenCalled();
    expect(firstTab.ticket()).toBeUndefined();
    expect(firstTab.store.getState().state).toBe("sessionLost");
    expect(clear).toHaveBeenCalledTimes(2);
  });

  it("rejects an unexpected status even when the token fields are present", async () => {
    const data = { access_token: "access", csrf_token: "csrf" };
    const adapter = vi.fn(async (config: InternalAxiosRequestConfig) => ({
      ...respond(config, data),
      status: 201,
    }));
    const service = createSessionService(createApiClient({ adapter }));
    const expected = { code: "INVALID_SESSION_RESPONSE" };
    await expect(service.readCsrf()).rejects.toMatchObject(expected);
    await expect(service.refresh("csrf")).rejects.toMatchObject(expected);
    await expect(
      service.login({ email: "owner@example.test", password: "test-password" }),
    ).rejects.toMatchObject(expected);
  });

  it("shares one refresh for concurrent unauthorized requests and replays both", async () => {
    const refreshed = Promise.withResolvers<{
      accessToken: string;
      csrfToken: string;
    }>();
    const refresh = vi.fn(() => refreshed.promise);
    const session = createSession(
      {
        login: async () => ({ accessToken: "old", csrfToken: "before" }),
        readCsrf: async () => "before",
        refresh,
        logout: async () => undefined,
      },
      vi.fn(),
    );
    await session.login({
      email: "user@example.test",
      password: "test-password",
    });
    const adapter = vi.fn(async (config: InternalAxiosRequestConfig) => {
      if (config.headers.get("Authorization") === "Bearer old") {
        throw new AxiosError("Expired", "ERR_BAD_REQUEST", config, null, {
          ...respond(config, {}),
          status: 401,
        });
      }
      return respond(config, config.headers.get("Authorization"));
    });
    const client = createApiClient({ adapter }, (instance) =>
      authorizeClient(
        instance,
        () => session,
        () => true,
      ),
    );
    const pending = Promise.all([client.get("/a"), client.get("/b")]);

    await vi.waitFor(() => {
      expect(adapter).toHaveBeenCalledTimes(2);
      expect(refresh).toHaveBeenCalledExactlyOnceWith("before");
    });
    refreshed.resolve({ accessToken: "new", csrfToken: "after" });

    const results = await pending;
    expect(results.map(({ data }) => data)).toEqual([
      "Bearer new",
      "Bearer new",
    ]);
    expect(refresh).toHaveBeenCalledOnce();
    expect(adapter).toHaveBeenCalledTimes(4);
  });

  it.each([
    { responseStatus: 401, state: "sessionLost", cleared: 2 },
    { responseStatus: 403, state: "signedIn", cleared: 1 },
  ])(
    "uses the server's $responseStatus after refresh to decide whether the session is usable",
    async ({ responseStatus, state, cleared }) => {
      const clear = vi.fn();
      const refresh = vi.fn(async () => ({
        accessToken: "renewed",
        csrfToken: "rotated",
      }));
      const session = createSession(
        {
          login: async () => ({ accessToken: "old", csrfToken: "before" }),
          readCsrf: async () => "current",
          refresh,
          logout: vi.fn(),
        },
        clear,
      );
      await session.login({
        email: "user@example.test",
        password: "test-password",
      });
      const adapter = vi.fn(async (config: InternalAxiosRequestConfig) => {
        const original = config.headers.get("Authorization") === "Bearer old";
        throw new AxiosError("Rejected", "ERR_BAD_REQUEST", config, null, {
          ...respond(config, {}),
          status: original ? 401 : responseStatus,
        });
      });
      const client = createApiClient({ adapter }, (instance) =>
        authorizeClient(
          instance,
          () => session,
          () => true,
        ),
      );

      await expect(client.get("/protected")).rejects.toMatchObject({
        status: responseStatus,
      });
      expect(session.store.getState().state).toBe(state);
      expect(session.ticket()?.accessToken).toBe(
        state === "signedIn" ? "renewed" : undefined,
      );
      expect(clear).toHaveBeenCalledTimes(cleared);
      expect(refresh).toHaveBeenCalledOnce();
      expect(adapter).toHaveBeenCalledTimes(2);
    },
  );

  it("does not clear a newer token when a delayed replay receives 401", async () => {
    const lateReplay = Promise.withResolvers<void>();
    const replayStarted = Promise.withResolvers<void>();
    const clear = vi.fn();
    const refresh = vi
      .fn()
      .mockResolvedValueOnce({
        accessToken: "middle",
        csrfToken: "middle-csrf",
      })
      .mockResolvedValueOnce({
        accessToken: "latest",
        csrfToken: "latest-csrf",
      });
    const session = createSession(
      {
        login: async () => ({ accessToken: "old", csrfToken: "before" }),
        readCsrf: async () => "current",
        refresh,
        logout: vi.fn(),
      },
      clear,
    );
    await session.login({
      email: "user@example.test",
      password: "test-password",
    });
    const adapter = vi.fn(async (config: InternalAxiosRequestConfig) => {
      const token = config.headers.get("Authorization");
      if (config.url === "/slow" && token === "Bearer middle") {
        replayStarted.resolve();
        await lateReplay.promise;
      }
      if (token === "Bearer latest") return respond(config, "OK");
      throw new AxiosError("Rejected", "ERR_BAD_REQUEST", config, null, {
        ...respond(config, {}),
        status: 401,
      });
    });
    const client = createApiClient({ adapter }, (instance) =>
      authorizeClient(
        instance,
        () => session,
        () => true,
      ),
    );
    const first = expect(client.get("/slow")).rejects.toMatchObject({
      status: 401,
    });
    await replayStarted.promise;
    await expect(client.get("/current")).resolves.toMatchObject({ data: "OK" });
    lateReplay.resolve();
    await first;
    expect(session.ticket()?.accessToken).toBe("latest");
    expect(session.store.getState().state).toBe("signedIn");
    expect(clear).toHaveBeenCalledOnce();
    expect(refresh).toHaveBeenCalledTimes(2);
  });

  it.each([
    { path: "/auth/v1/csrf", sessionState: "unavailable", attempts: 2 },
    { path: "/auth/v1/refresh", sessionState: "sessionLost", attempts: 2 },
  ])(
    "handles an incomplete token reply from $path according to whether rotation was requested",
    async ({ path, sessionState, attempts }) => {
      const adapter = vi.fn(async (config: InternalAxiosRequestConfig) =>
        respond(config, config.url === path ? {} : { csrf_token: "before" }),
      );
      const auth = createApiClient({ adapter, withCredentials: true });
      const session = createSession(createSessionService(auth), vi.fn());
      await session.restore();
      expect(session.store.getState().state).toBe(sessionState);
      expect(session.ticket()).toBeUndefined();
      await session.restore();
      expect(adapter).toHaveBeenCalledTimes(attempts);
    },
  );

  it("rejects a delayed request from the previous user", async () => {
    const refresh = vi.fn();
    const clear = vi.fn();
    const session = createSession(
      {
        login: async ({ email }) => ({ accessToken: email, csrfToken: "csrf" }),
        readCsrf: async () => "csrf",
        refresh,
        logout: async () => undefined,
      },
      clear,
    );
    await session.login({
      email: "first@example.test",
      password: "test-password",
    });
    const previous = session.ticket();
    expect(previous).toBeDefined();
    if (!previous) {
      throw new Error("No session ticket");
    }
    await session.login({
      email: "second@example.test",
      password: "test-password",
    });

    await expect(session.renew(previous)).rejects.toMatchObject({
      code: "SESSION_CHANGED",
    });
    expect(refresh).not.toHaveBeenCalled();
    expect(clear).toHaveBeenCalledTimes(2);
  });

  it("waits for an outstanding refresh before logout and cancels any old replay", async () => {
    const finishedRefresh = Promise.withResolvers<{
      accessToken: string;
      csrfToken: string;
    }>();
    const refresh = vi.fn(() => finishedRefresh.promise);
    const logout = vi.fn(async () => undefined);
    let currentCsrf = "old-csrf";
    const session = createSession(
      {
        login: async () => ({ accessToken: "old", csrfToken: "old-csrf" }),
        readCsrf: async () => currentCsrf,
        refresh,
        logout,
      },
      vi.fn(),
    );
    await session.login({
      email: "user@example.test",
      password: "test-password",
    });
    const adapter = vi.fn(async (config: InternalAxiosRequestConfig) => {
      throw new AxiosError("Expired", "ERR_BAD_REQUEST", config, null, {
        ...respond(config, {}),
        status: 401,
      });
    });
    const client = createApiClient({ adapter }, (instance) =>
      authorizeClient(
        instance,
        () => session,
        () => true,
      ),
    );
    const pending = expect(client.get("/record")).rejects.toMatchObject({
      kind: "canceled",
      code: "SESSION_CHANGED",
    });
    await vi.waitFor(() => expect(refresh).toHaveBeenCalledOnce());
    const signingOut = session.logout();
    expect(logout).not.toHaveBeenCalled();
    currentCsrf = "new-csrf";
    finishedRefresh.resolve({ accessToken: "rotated", csrfToken: "new-csrf" });
    await signingOut;
    await pending;
    expect(adapter).toHaveBeenCalledOnce();
    expect(logout).toHaveBeenCalledExactlyOnceWith("new-csrf");
    expect(session.store.getState()).toEqual({ state: "signedOut" });
    expect(session.ticket()).toBeUndefined();
  });

  it.each([
    { change: "logout", status: 200 },
    { change: "account switch", status: 200 },
    { change: "account switch", status: 503 },
  ])(
    "discards a delayed HTTP $status from an earlier session after $change",
    async ({ change, status }) => {
      const complete = Promise.withResolvers<void>();
      const clear = vi.fn();
      const refresh = vi.fn();
      const session = createSession(
        {
          login: async ({ email }) => ({
            accessToken: email,
            csrfToken: "csrf",
          }),
          readCsrf: async () => "csrf",
          refresh,
          logout: async () => undefined,
        },
        clear,
      );
      await session.login({
        email: "first@example.test",
        password: "test-password",
      });
      const adapter = vi.fn(async (config: InternalAxiosRequestConfig) => {
        if (config.url === "/auth/v1/me") {
          expect(config.headers.get("Authorization")).toBe(
            "Bearer first@example.test",
          );
          await complete.promise;
          if (status !== 200) {
            throw new AxiosError(
              "Unavailable",
              "ERR_BAD_RESPONSE",
              config,
              null,
              {
                ...respond(config, {}),
                status,
              },
            );
          }
          return respond(config, { name: "Previous account" });
        }
        return respond(config, config.headers.get("Authorization"));
      });
      const client = createApiClient({ adapter }, (instance) =>
        authorizeClient(
          instance,
          () => session,
          (path) => path !== "/public",
        ),
      );
      const applied = vi.fn();
      const pending = client
        .patch("/auth/v1/me", { name: "Previous account" })
        .then(applied);
      const rejected = expect(pending).rejects.toMatchObject({
        kind: "canceled",
        code: "SESSION_CHANGED",
      });
      expect(adapter).toHaveBeenCalledOnce();
      if (change === "logout") await session.logout();
      else
        await session.login({
          email: "second@example.test",
          password: "test-password",
        });
      complete.resolve();
      await rejected;
      expect(applied).not.toHaveBeenCalled();
      expect(refresh).not.toHaveBeenCalled();
      expect(clear).toHaveBeenCalledTimes(2);
      if (change !== "logout")
        await expect(client.get("/current")).resolves.toMatchObject({
          data: "Bearer second@example.test",
        });
    },
  );

  it("distinguishes a missing cookie from a session service outage", async () => {
    const readCsrf = vi.fn<() => Promise<string>>();
    readCsrf
      .mockRejectedValueOnce(
        new ApiError({
          kind: "network",
          code: "NETWORK_ERROR",
          message: "Offline",
          retryable: true,
        }),
      )
      .mockRejectedValueOnce(
        new ApiError({
          kind: "http",
          code: "UNAUTHENTICATED",
          message: "No cookie",
          status: 401,
          retryable: false,
        }),
      );
    const refresh = vi.fn();
    const session = createSession(
      { readCsrf, refresh, login: vi.fn(), logout: vi.fn() },
      vi.fn(),
    );

    await session.restore();
    expect(session.store.getState().state).toBe("unavailable");
    await session.restore();
    expect(session.store.getState().state).toBe("signedOut");
    expect(refresh).not.toHaveBeenCalled();
  });
});

describe("sign-in destination", () => {
  it("preserves only protected Weavo destinations", () => {
    expect(signInDestination("/projects/example/data?source=2")).toBe(
      "/projects/example/data?source=2",
    );
    expect(signInDestination("/account/settings")).toBe("/account/settings");
    for (const invalid of [
      "//example.test/a",
      "/\\example.test/a",
      "/projects/../login",
      "https://example.test/projects",
    ]) {
      expect(signInDestination(invalid)).toBe("/dashboard");
    }
  });
});
