import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { DashboardEntry } from "./DashboardEntry";
import type { ProjectListItem } from "../types/projectApi";

const { account, list, retarget, router } = vi.hoisted(() => ({
  account: { data: { userId: "owner", name: "Alex" } },
  list: vi.fn(),
  retarget: vi.fn(),
  router: { replace: vi.fn() },
}));
vi.mock("next/navigation", () => ({
  usePathname: () => "/dashboard",
  useRouter: () => router,
}));
vi.mock("@/features/auth/model/useCurrentAccount", () => ({
  useCurrentAccount: () => account,
}));
vi.mock("@/features/auth/model/signInMotion", () => ({
  useSignInMotion: () => ({ retargetDestination: retarget }),
}));
vi.mock("../model/projectServices", () => ({
  useProjectService: () => ({ list }),
}));

function project(id: string): ProjectListItem {
  return {
    kind: "available",
    id,
    name: id,
    purpose: "",
    emailEnabled: false,
    status: "READY",
    currentAnalysisId: null,
    currentJobId: null,
    lastSuccessAt: null,
  };
}

function openEntry() {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  render(
    <QueryClientProvider client={client}>
      <DashboardEntry />
    </QueryClientProvider>,
  );
}

describe("dashboard entry", () => {
  beforeEach(() => {
    localStorage.clear();
    list.mockReset();
    retarget.mockClear();
    router.replace.mockClear();
  });

  it("restores the current account's project and retargets the sign-in motion", async () => {
    localStorage.setItem("weavo:last-project:owner", "second");
    list.mockResolvedValue([project("first"), project("second")]);
    openEntry();

    await waitFor(() =>
      expect(router.replace).toHaveBeenCalledWith("/projects/second"),
    );
    expect(retarget).toHaveBeenCalledWith("/projects/second");
  });

  it("shows dashboard navigation without destinations while choosing a project", async () => {
    const pending = Promise.withResolvers<ProjectListItem[]>();
    list.mockReturnValue(pending.promise);
    openEntry();

    expect(screen.getByRole("heading", { name: "Dashboard" })).toBeVisible();
    for (const link of screen.getAllByRole("link", { name: "Data" })) {
      expect(link).toHaveAttribute("aria-disabled", "true");
      expect(link).not.toHaveAttribute("href");
    }
    expect(router.replace).not.toHaveBeenCalled();

    pending.resolve([project("first")]);
    await waitFor(() =>
      expect(router.replace).toHaveBeenCalledWith("/projects/first"),
    );
  });

  it("skips a remembered project whose deletion is in progress", async () => {
    localStorage.setItem("weavo:last-project:owner", "removed");
    localStorage.setItem("weavo:last-project:other", "second");
    list.mockResolvedValue([
      { id: "removed", name: "Removed", kind: "blocked", status: "DELETING" },
      project("first"),
      project("second"),
    ]);
    openEntry();

    await waitFor(() =>
      expect(router.replace).toHaveBeenCalledWith("/projects/first"),
    );
  });

  it("opens project creation after a successful empty lookup", async () => {
    list.mockResolvedValue([]);
    openEntry();

    await waitFor(() =>
      expect(router.replace).toHaveBeenCalledWith("/projects/new"),
    );
  });

  it("keeps a lookup failure visible and retries before choosing a project", async () => {
    list.mockRejectedValueOnce(new Error("Unavailable"));
    list.mockResolvedValue([project("first")]);
    openEntry();

    expect(await screen.findByRole("alert")).toBeVisible();
    expect(router.replace).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "Try again" }));
    await waitFor(() =>
      expect(router.replace).toHaveBeenCalledWith("/projects/first"),
    );
  });
});
