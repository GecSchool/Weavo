import { expect, it, vi } from "vitest";
import { render, screen } from "@testing-library/react";
import { ProjectDashboardRoutePending } from "./ProjectDashboardRoutePending";
import ProjectDashboardPage from "@/app/projects/[projectId]/page";

vi.mock("next/navigation", () => ({
  useSearchParams: () => new URLSearchParams("source=&job=example-job"),
  useRouter: () => ({ push: vi.fn() }),
  usePathname: () => "/projects/example",
}));
vi.mock("./ProjectWorkspace", () => ({
  ProjectWorkspace: ({ children }: { children: React.ReactNode }) => (
    <div>{children}</div>
  ),
}));

it("shows the same task view before and after loading when the source parameter is empty", async () => {
  render(<ProjectDashboardRoutePending label="Checking session…" />);
  expect(
    screen.getByRole("heading", { name: "Collection task" }),
  ).toBeVisible();
  const ready = await ProjectDashboardPage({
    params: Promise.resolve({ projectId: "example" }),
    searchParams: Promise.resolve({ source: "", job: "example-job" }),
  });
  expect(ready.props.children.props.view).toEqual({
    sourceId: undefined,
    jobId: "example-job",
    analysisId: undefined,
  });
});
