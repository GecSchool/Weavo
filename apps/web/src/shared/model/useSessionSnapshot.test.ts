import { act, renderHook } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { useSessionSnapshot, writeSessionSnapshot } from "./useSessionSnapshot";

afterEach(() => {
  vi.restoreAllMocks();
  sessionStorage.clear();
});

it("keeps a receipt when session storage fails and only updates subscribers for that key", () => {
  vi.spyOn(Storage.prototype, "setItem").mockImplementationOnce(() => {
    throw new DOMException("Storage unavailable", "QuotaExceededError");
  });
  const otherRender = vi.fn();
  const { result, unmount } = renderHook(() => useSessionSnapshot("receipt"));
  renderHook(() => {
    otherRender();
    return useSessionSnapshot("other-receipt");
  });
  otherRender.mockClear();

  act(() => writeSessionSnapshot("receipt", "first-job"));
  expect(result.current).toBe("first-job");
  expect(sessionStorage.getItem("receipt")).toBeNull();
  expect(otherRender).not.toHaveBeenCalled();

  unmount();
  const restored = renderHook(() => useSessionSnapshot("receipt"));
  expect(restored.result.current).toBe("first-job");

  act(() => writeSessionSnapshot("receipt", "next-job"));
  expect(restored.result.current).toBe("next-job");
  expect(sessionStorage.getItem("receipt")).toBe("next-job");
});
