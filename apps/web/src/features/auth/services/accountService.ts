import type { AxiosInstance, AxiosResponse } from "axios";
import { ApiError } from "@/shared/types/ApiError";
import type { Account, AccountService } from "../types/account";

const verificationPaths = {
  signup: {
    request: "/auth/v1/email-verifications",
    submit: "/auth/v1/signup",
    proof: "verification_token",
    password: "password",
    successStatus: 201,
  },
  reset: {
    request: "/auth/v1/password-reset-requests",
    submit: "/auth/v1/password-resets",
    proof: "reset_token",
    password: "new_password",
    successStatus: 204,
  },
} as const;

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

function expectStatus(response: AxiosResponse<unknown>, status: number) {
  if (response.status !== status) {
    throw invalidResponse();
  }
}

function readAccount(body: unknown): Account {
  return {
    userId: readString(body, "user_id"),
    email: readString(body, "email"),
    name: readString(body, "name"),
  };
}

export function createAccountService(client: AxiosInstance): AccountService {
  return {
    async sendCode(purpose, email) {
      const response = await client.post(verificationPaths[purpose].request, {
        email,
      });
      expectStatus(response, 202);
    },
    async confirmCode(purpose, input) {
      const { request, proof } = verificationPaths[purpose];
      const response = await client.post<unknown>(`${request}/confirm`, input);
      expectStatus(response, 200);
      return readString(response.data, proof);
    },
    async submitPassword(purpose, input) {
      const path = verificationPaths[purpose];
      const response = await client.post<unknown>(path.submit, {
        email: input.email,
        [path.proof]: input.proof,
        [path.password]: input.password,
      });
      expectStatus(response, path.successStatus);
      if (purpose === "signup") {
        readString(response.data, "user_id");
      }
    },
    async getAccount(signal) {
      const { data } = await client.get<unknown>("/auth/v1/me", { signal });
      return readAccount(data);
    },
    async updateName(name) {
      const { data } = await client.patch<unknown>("/auth/v1/me", { name });
      return readAccount(data);
    },
    async withdraw() {
      const response = await client.delete<unknown>("/auth/v1/me");
      expectStatus(response, 202);
      if (readString(response.data, "status") !== "ACCEPTED") {
        throw invalidResponse();
      }
      return { jobId: readString(response.data, "job_id") };
    },
  };
}
