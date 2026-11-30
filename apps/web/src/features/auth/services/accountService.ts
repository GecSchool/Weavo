import type { AxiosInstance } from "axios";
import { ApiError } from "@/shared/types/ApiError";
import type { Account, AccountService } from "../types/account";

function invalidResponse() {
  return new ApiError({
    kind: "http",
    code: "INVALID_ACCOUNT_RESPONSE",
    message: "Auth returned an unexpected response.",
    retryable: false,
  });
}

function readString(body: unknown, key: string) {
  if (body && typeof body === "object" && key in body) {
    const value = (body as Record<string, unknown>)[key];
    if (typeof value === "string" && value.trim()) {
      return value;
    }
  }
  throw invalidResponse();
}

function readAccount(body: unknown): Account {
  return {
    userId: readString(body, "user_id"),
    email: readString(body, "email"),
    name: readString(body, "name"),
  };
}

export function createAccountService(
  client: AxiosInstance,
): Pick<AccountService, "getAccount"> {
  return {
    async getAccount(signal) {
      const { data } = await client.get<unknown>("/auth/v1/me", { signal });
      return readAccount(data);
    },
  };
}
