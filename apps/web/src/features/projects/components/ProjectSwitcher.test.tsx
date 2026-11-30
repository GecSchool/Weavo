import { fireEvent, render, screen } from "@testing-library/react";
import { expect, it, vi } from "vitest";
import { ProjectSwitcher } from "./ProjectSwitcher";

vi.mock("next/navigation", () => ({
  usePathname: () => "/projects/current",
}));
vi.mock("../model/useProjectSwitcher", () => ({
  useProjectSwitcher: () => ({ items: [], pending: false, failed: false }),
}));

it("mounts a fresh animated panel each time the selector opens", () => {
  render(<ProjectSwitcher projectId="current" name="Current project" />);
  const trigger = screen.getByLabelText(
    "Switch project, current project Current project",
  );
  const details = trigger.closest("details")!;
  const setOpen = (open: boolean) => {
    details.open = open;
    fireEvent(details, new Event("toggle"));
  };

  expect(trigger.nextElementSibling).toBeNull();
  setOpen(true);
  const initialPanel = trigger.nextElementSibling;
  expect(initialPanel).toHaveClass("motion-safe:animate-disclosure-open");
  expect(screen.getByRole("link", { name: "New project" })).toBeVisible();

  setOpen(false);
  expect(initialPanel).not.toBeInTheDocument();
  setOpen(true);
  const reopenedPanel = trigger.nextElementSibling;
  expect(reopenedPanel).not.toBe(initialPanel);
  expect(reopenedPanel).toHaveClass("motion-safe:animate-disclosure-open");

  // The browser can combine a close and an immediate reopen into one toggle.
  details.open = false;
  setOpen(true);
  expect(trigger.nextElementSibling).not.toBe(reopenedPanel);
});
