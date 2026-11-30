import { render, screen } from "@testing-library/react";
import { expect, it, vi } from "vitest";
import DashboardPage from "./page";

vi.mock("next/navigation", () => ({
  usePathname: () => "/dashboard",
  useRouter: () => ({ replace: vi.fn() }),
}));
vi.mock("@/features/auth/model/AuthProvider", () => ({
  useSessionState: () => "checking",
  useAuthRuntime: () => ({ session: { restore: vi.fn() } }),
}));
vi.mock("@/features/projects/components/DashboardEntry", () => ({
  DashboardEntry: () => <p>Loaded dashboard</p>,
}));

it("shows the dashboard frame before the session is restored", () => {
  render(<DashboardPage />);
  expect(screen.getByRole("heading", { name: "Dashboard" })).toBeVisible();
  expect(
    screen.getByRole("region", { name: "Project overview" }),
  ).toBeVisible();
  expect(screen.getByRole("region", { name: "Sources" })).toBeVisible();
  expect(screen.getByRole("region", { name: "Recent activity" })).toBeVisible();
  expect(screen.getAllByRole("link", { name: "Data" })[0]).toHaveAttribute(
    "aria-disabled",
    "true",
  );
  expect(screen.queryByText("Loaded dashboard")).not.toBeInTheDocument();
});
