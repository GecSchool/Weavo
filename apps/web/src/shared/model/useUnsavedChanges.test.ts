import { renderHook } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { useUnsavedChanges } from "./useUnsavedChanges";

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

function navigationEvent(
  navigationType: string,
  { cancelable = true, sameDocument = true } = {},
) {
  return Object.assign(new Event("navigate", { cancelable }), {
    navigationType,
    destination: { sameDocument },
  });
}

it("guards only cancelable history traversals while the page has unsaved input", () => {
  const navigation = new EventTarget();
  vi.stubGlobal("navigation", navigation);
  const confirm = vi
    .spyOn(window, "confirm")
    .mockReturnValueOnce(false)
    .mockReturnValueOnce(true);
  const { rerender, unmount } = renderHook(
    (dirty) => useUnsavedChanges(dirty),
    { initialProps: false },
  );

  expect(navigation.dispatchEvent(navigationEvent("traverse"))).toBe(true);
  rerender(true);
  expect(navigation.dispatchEvent(navigationEvent("push"))).toBe(true);
  expect(navigation.dispatchEvent(navigationEvent("replace"))).toBe(true);
  expect(
    navigation.dispatchEvent(
      navigationEvent("traverse", { cancelable: false }),
    ),
  ).toBe(true);
  expect(
    navigation.dispatchEvent(
      navigationEvent("traverse", { sameDocument: false }),
    ),
  ).toBe(true);
  expect(confirm).not.toHaveBeenCalled();

  expect(navigation.dispatchEvent(navigationEvent("traverse"))).toBe(false);
  expect(navigation.dispatchEvent(navigationEvent("traverse"))).toBe(true);
  expect(confirm).toHaveBeenCalledTimes(2);

  unmount();
  expect(navigation.dispatchEvent(navigationEvent("traverse"))).toBe(true);
  expect(confirm).toHaveBeenCalledTimes(2);
});
