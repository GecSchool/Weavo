import type { AxiosInstance, AxiosResponse } from "axios";
import type { SessionService, SessionTokens } from "../types/session";
import { ApiError } from "@/shared/types/ApiError";

function invalidResponse() {
  return new ApiError({
    kind: "http",
    code: "INVALID_SESSION_RESPONSE",
    message: "Auth returned an unexpected session response.",
    retryable: false,
  });
}

function responseBody(response: AxiosResponse<unknown>, status: number) {
  if (response.status !== status) throw invalidResponse();
  return response.data;
}

function readToken(body: unknown, key: string): string {
  if (body !== null && typeof body === "object" && key in body) {
    const value: unknown = (body as Record<string, unknown>)[key];
    if (typeof value === "string" && value.trim()) {
      return value;
    }
  }

  throw invalidResponse();
}

function readTokens(body: unknown): SessionTokens {
  return {
    accessToken: readToken(body, "access_token"),
    csrfToken: readToken(body, "csrf_token"),
  };
}

export function createSessionService(client: AxiosInstance): SessionService {
  return {
    async login(credentials) {
      const response = await client.post<unknown>(
        "/auth/v1/login",
        credentials,
        { withCredentials: true },
      );
      return readTokens(responseBody(response, 200));
    },
    async readCsrf() {
      const response = await client.get<unknown>("/auth/v1/csrf", {
        withCredentials: true,
      });
      return readToken(responseBody(response, 200), "csrf_token");
    },
    async refresh(csrfToken) {
      const response = await client.post<unknown>(
        "/auth/v1/refresh",
        undefined,
        {
          withCredentials: true,
          headers: { "X-CSRF-Token": csrfToken },
        },
      );
      return readTokens(responseBody(response, 200));
    },
    async logout(csrfToken) {
      const response = await client.post<unknown>(
        "/auth/v1/logout",
        undefined,
        {
          withCredentials: true,
          headers: { "X-CSRF-Token": csrfToken },
        },
      );
      if (response.status !== 204) throw invalidResponse();
    },
  };
}
