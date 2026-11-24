import { describe, expect, it, vi } from "vitest";
import { ApiError } from "@/shared/types/ApiError";
import { createQueryClient } from "./createQueryClient";

describe("createQueryClient", () => {
  it("keeps query data scoped to the client and disables mutation retries", () => {
    const client = createQueryClient();
    client.setQueryData(["projects"], ["project"]);
    expect(createQueryClient().getQueryData(["projects"])).toBeUndefined();
    expect(client.getDefaultOptions().mutations?.retry).toBe(false);
  });

  it("retries a transient query once and a rejected query zero times", async () => {
    const client = createQueryClient();
    const unavailable = new ApiError({
      kind: "http",
      code: "DOWN",
      message: "Unavailable",
      retryable: true,
      status: 503,
    });
    const denied = new ApiError({
      kind: "http",
      code: "DENIED",
      message: "Denied",
      retryable: false,
      status: 403,
    });
    const transient = vi
      .fn()
      .mockRejectedValueOnce(unavailable)
      .mockResolvedValueOnce("ok");
    const rejected = vi.fn().mockRejectedValue(denied);
    await expect(
      client.fetchQuery({
        queryKey: ["transient"],
        queryFn: transient,
        retryDelay: 0,
      }),
    ).resolves.toBe("ok");
    await expect(
      client.fetchQuery({
        queryKey: ["rejected"],
        queryFn: rejected,
        retryDelay: 0,
      }),
    ).rejects.toBe(denied);
    expect(transient).toHaveBeenCalledTimes(2);
    expect(rejected).toHaveBeenCalledTimes(1);
  });
});
