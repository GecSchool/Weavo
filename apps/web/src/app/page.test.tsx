import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import Home from "@/app/page";

describe("Home", () => {
  it("introduces Weavo and provides a sign-in path to unauthenticated visitors", () => {
    render(<Home />);
    expect(
      screen.getByRole("heading", {
        name: "Turn public web pages into structured data",
      }),
    ).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Sign in" })).toHaveAttribute(
      "href",
      "/login",
    );
  });
});
vi.mock("@/features/auth/model/AuthProvider", () => ({
  useSessionState: () => "signedOut",
}));
