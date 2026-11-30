import { useContext } from "react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { render, screen, waitFor } from "@testing-library/react";
import AccountSettingsLayout from "@/app/account/settings/layout";
import { AccountSettingsFrameContext } from "@/features/auth/model/accountSettingsFrameContext";
import { QueryProvider } from "@/shared/providers/QueryProvider";

const list = vi.hoisted(() => vi.fn());

vi.mock("next/navigation", () => ({
  usePathname: () => "/account/settings",
}));
vi.mock("../model/projectServices", () => ({
  useProjectService: () => ({ list }),
}));

function AccountContent({ checking }: { checking?: boolean }) {
  const renderFrame = useContext(AccountSettingsFrameContext);
  return renderFrame?.({
    userId: checking ? undefined : "user",
    disabled: checking,
    children: <h1>Account settings</h1>,
  });
}

function show(checking = false) {
  render(
    <QueryProvider>
      <AccountSettingsLayout>
        <AccountContent checking={checking} />
      </AccountSettingsLayout>
    </QueryProvider>,
  );
}

describe("account navigation", () => {
  beforeEach(() => {
    list.mockReset();
    window.localStorage.clear();
  });

  it("uses the last accessible project and marks Account settings current", async () => {
    list.mockResolvedValue([
      { kind: "available", id: "first", name: "First", status: "READY" },
      { kind: "available", id: "last", name: "Last", status: "READY" },
    ]);
    window.localStorage.setItem("weavo:last-project:user", "last");
    show();
    await waitFor(() => {
      expect(screen.getAllByRole("link", { name: "Data" })[0]).toHaveAttribute(
        "href",
        "/projects/last/data",
      );
    });
    expect(
      screen.getAllByRole("link", { name: "Account settings" })[0],
    ).toHaveAttribute("aria-current", "page");
  });

  it("keeps menu labels inert during session restore without reading projects", () => {
    show(true);
    expect(
      screen.getByRole("heading", { name: "Account settings" }),
    ).toBeVisible();
    expect(screen.getAllByRole("link", { name: "Data" })[0]).toHaveAttribute(
      "aria-disabled",
      "true",
    );
    expect(list).not.toHaveBeenCalled();
  });
});
