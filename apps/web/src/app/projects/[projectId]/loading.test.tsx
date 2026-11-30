import { render, screen } from "@testing-library/react";
import { expect, it, vi } from "vitest";
import Loading from "./loading";

vi.mock("next/navigation", () => ({
  usePathname: () => "/projects/project/analyses/draft",
}));

it("shows the review dashboard shell and Sources placeholders while the route loads", () => {
  render(<Loading />);

  expect(
    screen.getByRole("heading", { name: "Review analysis" }),
  ).toBeVisible();
  const sources = screen
    .getByRole("heading", { name: "Sources" })
    .closest("section");
  expect(sources).toHaveAttribute("aria-busy", "true");
  expect(
    document.querySelector('[class*="animate-operation-progress"]'),
  ).toBeNull();
  expect(
    screen.queryByRole("heading", { name: "Analysis in progress" }),
  ).not.toBeInTheDocument();
  expect(screen.getByRole("status")).toHaveTextContent("Loading project page…");
});
