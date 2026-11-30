import type { InternalAxiosRequestConfig } from "axios";
import { describe, expect, it, vi } from "vitest";
import { createApiClient } from "@/shared/services/apiClients";
import { createAccountService } from "./accountService";

describe("account verification requests", () => {
  it.each([
    [
      "signup",
      "/auth/v1/email-verifications",
      "/auth/v1/signup",
      "verification_token",
      "password",
      201,
    ],
    [
      "reset",
      "/auth/v1/password-reset-requests",
      "/auth/v1/password-resets",
      "reset_token",
      "new_password",
      204,
    ],
  ] as const)(
    "uses the %s endpoints and preserves leading zeroes",
    async (
      purpose,
      verificationPath,
      submitPath,
      proofField,
      passwordField,
      submitStatus,
    ) => {
      const confirmPath = `${verificationPath}/confirm`;
      const adapter = vi.fn(async (config: InternalAxiosRequestConfig) => ({
        config,
        status:
          config.url === submitPath
            ? submitStatus
            : config.url === confirmPath
              ? 200
              : 202,
        statusText: "OK",
        headers: {},
        data:
          config.url === confirmPath
            ? { [proofField]: "proof" }
            : { user_id: "user" },
      }));
      const service = createAccountService(createApiClient({ adapter }));
      const email = "user@example.test";
      await service.sendCode(purpose, email);
      const proof = await service.confirmCode(purpose, {
        email,
        code: "001234",
      });
      await service.submitPassword(purpose, {
        email,
        proof,
        password: "New!password7",
      });

      expect(
        adapter.mock.calls.map(([config]) => [
          config.url,
          JSON.parse(String(config.data)),
        ]),
      ).toEqual([
        [verificationPath, { email }],
        [confirmPath, { email, code: "001234" }],
        [
          submitPath,
          { email, [proofField]: "proof", [passwordField]: "New!password7" },
        ],
      ]);
    },
  );

  it("requires a documented acceptance before reporting a withdrawal or code send", async () => {
    const service = createAccountService(
      createApiClient({
        adapter: async (config) => ({
          config,
          status: config.method === "delete" ? 202 : 200,
          statusText: "OK",
          headers: {},
          data: { status: "UNKNOWN", job_id: "job" },
        }),
      }),
    );
    await expect(
      service.sendCode("reset", "user@example.test"),
    ).rejects.toMatchObject({
      code: "INVALID_ACCOUNT_RESPONSE",
    });
    await expect(service.withdraw()).rejects.toMatchObject({
      code: "INVALID_ACCOUNT_RESPONSE",
    });
  });

  it("requires a 200 confirmation response before using an enrollment proof", async () => {
    const service = createAccountService(
      createApiClient({
        adapter: async (config) => ({
          config,
          status: 201,
          statusText: "Created",
          headers: {},
          data: { verification_token: "test-proof" },
        }),
      }),
    );
    await expect(
      service.confirmCode("signup", {
        email: "user@example.test",
        code: "001234",
      }),
    ).rejects.toMatchObject({ code: "INVALID_ACCOUNT_RESPONSE" });
  });
});
