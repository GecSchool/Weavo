import { describe, expect, it, vi } from "vitest";
import { ApiError } from "@/shared/types/ApiError";
import {
  isCreationRetryExpired,
  readCreationAttempt,
  startInitialAnalysis,
  writeCreationAttempt,
  type CreationAttempt,
} from "./projectCreation";

describe("project creation recovery", () => {
  const attempt: CreationAttempt = {
    key: "original-request",
    startedAt: 100,
    input: {
      name: "Original",
      purpose: "Track notices",
      sourceUrls: ["https://example.test/notices?page=1&filter=active"],
      emailEnabled: false,
    },
  };
  it("restores the same body and key in the same tab, scoped to the account", () => {
    writeCreationAttempt(window.sessionStorage, "first-user", attempt);
    expect(readCreationAttempt(window.sessionStorage, "first-user")).toEqual(
      attempt,
    );
    expect(
      readCreationAttempt(window.sessionStorage, "second-user"),
    ).toBeNull();
    writeCreationAttempt(window.sessionStorage, "first-user", null);
    expect(readCreationAttempt(window.sessionStorage, "first-user")).toBeNull();
  });

  it("does not retry uncertain creation after the minimum server retention", () => {
    const expiry = attempt.startedAt + 24 * 60 * 60 * 1_000;
    expect(isCreationRetryExpired(attempt, expiry - 1)).toBe(false);
    expect(isCreationRetryExpired(attempt, expiry)).toBe(true);
    expect(
      isCreationRetryExpired({ ...attempt, projectId: "created" }, expiry),
    ).toBe(false);
  });

  it("reopens the current analysis when Control reports a concurrent start", async () => {
    const service = {
      get: vi
        .fn()
        .mockResolvedValueOnce({ currentAnalysisId: null })
        .mockResolvedValueOnce({ currentAnalysisId: "current-analysis" }),
      listSources: vi.fn().mockResolvedValue([{ id: "s1" }, { id: "s2" }]),
      beginAnalysis: vi.fn().mockRejectedValue(
        new ApiError({
          kind: "http",
          status: 409,
          code: "ANALYSIS_IN_PROGRESS",
          message: "Running",
          retryable: false,
        }),
      ),
    };
    await expect(startInitialAnalysis(service, "project")).resolves.toBe(
      "current-analysis",
    );
    expect(service.listSources).toHaveBeenCalledWith("project");
    expect(service.beginAnalysis).toHaveBeenCalledWith(
      "project",
      ["s1", "s2"],
      "initial",
    );
    expect(service.get).toHaveBeenCalledWith("project");
    expect(service.get).toHaveBeenCalledTimes(2);
  });
});
