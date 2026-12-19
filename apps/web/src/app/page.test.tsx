import { fireEvent, render, screen, within } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import Home from "@/app/page";

const { useSessionState } = vi.hoisted(() => ({
  useSessionState: vi.fn(() => "signedOut"),
}));

vi.mock("@/features/auth/model/AuthProvider", () => ({ useSessionState }));

describe("Home", () => {
  beforeEach(() => {
    useSessionState.mockReturnValue("signedOut");
  });

  it("introduces Weavo and offers signup and sign-in to visitors", () => {
    render(<Home />);
    expect(
      screen.getByRole("heading", {
        name: "Turn text from public websites into one structured dataset",
      }),
    ).toBeInTheDocument();

    for (const link of screen.getAllByRole("link", { name: "Sign in" })) {
      expect(link).toHaveAttribute("href", "/login");
    }
    for (const link of screen.getAllByRole("link", { name: "Get started" })) {
      expect(link).toHaveAttribute("href", "/signup");
    }
  });

  it("keeps the actions hidden while checking and shows them after the session resolves", () => {
    useSessionState.mockReturnValue("checking");
    const { rerender } = render(<Home />);
    expect(screen.getAllByRole("status", { name: "" }).length).toBeGreaterThan(
      0,
    );
    expect(
      screen.queryByRole("link", { name: "Sign in" }),
    ).not.toBeInTheDocument();
    expect(
      screen.queryByRole("link", { name: "Get started" }),
    ).not.toBeInTheDocument();

    useSessionState.mockReturnValue("signedOut");
    rerender(<Home />);
    expect(screen.getAllByRole("link", { name: "Sign in" })).toHaveLength(4);
    expect(screen.getAllByRole("link", { name: "Get started" })).toHaveLength(
      4,
    );
  });

  it("offers the dashboard to signed-in users", () => {
    useSessionState.mockReturnValue("signedIn");
    render(<Home />);

    expect(
      screen.queryByRole("link", { name: "Sign in" }),
    ).not.toBeInTheDocument();
    for (const link of screen.getAllByRole("link", {
      name: "Open dashboard",
    })) {
      expect(link).toHaveAttribute("href", "/dashboard");
    }
  });

  it("filters only the interactive records preview", () => {
    render(<Home />);
    const [heroTable, previewTable] = screen.getAllByRole("table");

    fireEvent.click(screen.getByRole("button", { name: "City" }));
    expect(screen.getByRole("button", { name: "City" })).toHaveAttribute(
      "aria-pressed",
      "true",
    );
    expect(within(previewTable).getAllByRole("row")).toHaveLength(3);
    expect(
      within(previewTable).queryByText("Applied Urban Data Fellowship"),
    ).not.toBeInTheDocument();
    expect(
      within(heroTable).getByText("Applied Urban Data Fellowship"),
    ).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "University" }));
    expect(
      within(previewTable).getByText("Applied Urban Data Fellowship"),
    ).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "All" }));
    expect(within(previewTable).getAllByRole("row")).toHaveLength(5);
  });
});
