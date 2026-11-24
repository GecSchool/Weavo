import { AxiosError, CanceledError } from "axios";
import { describe, expect, it, vi } from "vitest";
import { createApiClient, createWeavoClients } from "./apiClients";

describe("createApiClient", () => {
  it("keeps the configured service origin and credential policy", async () => {
    const client = createApiClient({
      baseURL: "https://auth.example.test",
      withCredentials: true,
      adapter: async (config) => ({
        data: {
          url: client.getUri(config),
          credentials: config.withCredentials,
          accept: config.headers.get("Accept"),
        },
        status: 200,
        statusText: "OK",
        headers: {},
        config,
      }),
    });

    await expect(client.get("/auth/v1/csrf")).resolves.toMatchObject({
      data: {
        url: "https://auth.example.test/auth/v1/csrf",
        credentials: true,
        accept: "application/json",
      },
    });
    expect(client.getUri({ url: "https://other.example.test/x" })).toBe(
      "https://auth.example.test/https://other.example.test/x",
    );
  });

  it("preserves the documented error fields without returning Axios config", async () => {
    const client = createApiClient({
      adapter: async (config) => {
        throw new AxiosError("unexpected", "ERR_BAD_REQUEST", config, null, {
          data: {
            error: {
              code: "REVISION_CONFLICT",
              message: "Candidate changed.",
              retryable: false,
              details: { current_revision: 3 },
            },
          },
          status: 409,
          statusText: "Conflict",
          headers: {},
          config,
        });
      },
    });

    const request = client.patch(
      "/candidate",
      {},
      {
        headers: { Authorization: "Bearer example" },
      },
    );
    await expect(request).rejects.toMatchObject({
      kind: "http",
      status: 409,
      code: "REVISION_CONFLICT",
      message: "Candidate changed.",
      details: { current_revision: 3 },
      retryable: false,
    });
    await expect(request).rejects.not.toHaveProperty("config");
  });

  it.each([
    [
      409,
      { code: "REVISION_CONFLICT", current_revision: 5 },
      { current_revision: 5 },
    ],
    [409, { code: "NO_ACTIVE_SOURCES" }, undefined],
    [
      422,
      {
        code: "INVALID_CANDIDATE",
        errors: [{ path: "fields[0].api_name", message: "Already used" }],
      },
      { errors: [{ path: "fields[0].api_name", message: "Already used" }] },
    ],
  ] as const)(
    "decodes the documented flat HTTP %s response",
    async (status, data, details) => {
      const client = createApiClient({
        adapter: async (config) => {
          throw new AxiosError("rejected", "ERR_BAD_REQUEST", config, null, {
            data,
            status,
            statusText: "",
            headers: {},
            config,
          });
        },
      });
      await expect(client.patch("/path")).rejects.toMatchObject({
        kind: "http",
        status,
        code: data.code,
        details,
        retryable: false,
      });
    },
  );

  it.each([
    [new AxiosError("network failure", "ERR_NETWORK"), "network", true],
    [new AxiosError("deadline", "ETIMEDOUT"), "timeout", true],
    [new CanceledError(), "canceled", false],
  ])("classifies %s", async (failure, kind, retryable) => {
    const client = createApiClient({
      adapter: () => Promise.reject(failure),
    });

    await expect(client.get("/status")).rejects.toMatchObject({
      kind,
      retryable,
    });
  });
});

describe("createWeavoClients", () => {
  it("limits cookie requests to Auth and applies the three public URLs", () => {
    vi.stubEnv("NEXT_PUBLIC_AUTH_API_URL", "https://auth.example.test");
    vi.stubEnv("NEXT_PUBLIC_CONTROL_API_URL", "https://control.example.test");
    vi.stubEnv("NEXT_PUBLIC_DATA_API_URL", "https://data.example.test");

    try {
      const { auth, control, data } = createWeavoClients();
      expect(auth.defaults.baseURL).toBe("https://auth.example.test");
      expect(control.defaults.baseURL).toBe("https://control.example.test");
      expect(data.defaults.baseURL).toBe("https://data.example.test");
      expect(auth.defaults.withCredentials).toBe(true);
      expect(control.defaults.withCredentials).not.toBe(true);
      expect(data.defaults.withCredentials).not.toBe(true);
    } finally {
      vi.unstubAllEnvs();
    }
  });
});
