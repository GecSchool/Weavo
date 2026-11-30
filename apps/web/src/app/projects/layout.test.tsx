import { render, screen, within } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { SessionState } from "@/features/auth/types/session";
import { ProjectWorkspace } from "@/features/projects/components/ProjectWorkspace";
import Loading from "./[projectId]/loading";
import ProjectsLayout from "./layout";

const { route, replace } = vi.hoisted(() => ({
  route: {
    pathname: "/projects/project",
    search: "",
    session: "checking" as SessionState,
  },
  replace: vi.fn(),
}));

vi.mock("next/navigation", () => ({
  useSearchParams: () => new URLSearchParams(route.search),
  usePathname: () => route.pathname,
  useRouter: () => ({ replace }),
}));
vi.mock("@/features/auth/model/AuthProvider", () => ({
  useSessionState: () => route.session,
  useAuthRuntime: () => ({ session: { restore: vi.fn() } }),
}));
vi.mock("@/features/projects/components/ProjectSwitcher", () => ({
  ProjectSwitcher: ({ name }: { name: string }) => <span>{name}</span>,
}));

function dashboard() {
  return (
    <ProjectsLayout>
      <ProjectWorkspace
        projectId="project"
        name="My project"
        section="Dashboard"
      >
        <h1>Dashboard</h1>
        <button>Run collection</button>
      </ProjectWorkspace>
    </ProjectsLayout>
  );
}

describe("project dashboard loading", () => {
  beforeEach(() => {
    route.pathname = "/projects/project";
    route.search = "";
    route.session = "checking";
    replace.mockClear();
  });

  it("shows the heading and inert menu before restoring the session", () => {
    const view = render(dashboard());
    expect(screen.getByRole("heading", { name: "Dashboard" })).toBeVisible();
    expect(screen.getByRole("status")).toHaveTextContent(
      "Checking your session",
    );
    for (const menu of screen.getAllByRole("navigation", {
      name: "Workspace",
    })) {
      const links = within(menu).getAllByRole("link");
      expect(links).toHaveLength(5);
      for (const link of links) {
        expect(link).toHaveAttribute("aria-disabled", "true");
        expect(link).not.toHaveAttribute("href");
      }
    }
    expect(screen.queryByText("My project")).not.toBeInTheDocument();
    expect(
      screen.queryByRole("button", { name: "Run collection" }),
    ).not.toBeInTheDocument();

    route.session = "signedIn";
    view.rerender(dashboard());
    expect(screen.getAllByRole("link", { name: "Data" })[0]).toHaveAttribute(
      "href",
      "/projects/project/data",
    );
    expect(
      screen.getByRole("button", { name: "Run collection" }),
    ).toBeVisible();
  });

  it("redirects a missing session and keeps a protected screen unmounted", () => {
    window.history.replaceState(null, "", route.pathname);
    route.session = "signedOut";
    render(dashboard());
    expect(replace).toHaveBeenCalledWith("/login?next=%2Fprojects%2Fproject");
    expect(screen.queryByText("My project")).not.toBeInTheDocument();
  });

  it("keeps the dashboard frame while the route is loading", () => {
    render(<Loading />);
    expect(screen.getByRole("heading", { name: "Dashboard" })).toBeVisible();
    expect(screen.getByRole("status")).toHaveTextContent(
      "Loading project page",
    );
  });

  it.each([
    [
      "source=notices",
      "Source details",
      "Latest collection",
      "Recent collections",
    ],
    ["job=run", "Collection task", "Task status", "Source results"],
  ])(
    "keeps fixed detail content visible for %s while restoring the session",
    (search, title, primary, secondary) => {
      route.search = search;
      render(dashboard());
      expect(screen.getByRole("heading", { name: title })).toBeVisible();
      expect(screen.getByRole("heading", { name: primary })).toBeVisible();
      expect(screen.getByRole("heading", { name: secondary })).toBeVisible();
    },
  );

  it("shows the disabled project creation form while checking the session", () => {
    route.pathname = "/projects/new";
    render(<ProjectsLayout>Protected project creation</ProjectsLayout>);
    expect(
      screen.getByRole("heading", { name: "Create a project" }),
    ).toBeVisible();
    expect(screen.getByLabelText("Project name")).toBeDisabled();
    expect(screen.getByLabelText("Public URL 1")).toBeDisabled();
    expect(
      screen.getByRole("button", { name: "Add another URL" }),
    ).toBeDisabled();
    expect(
      screen.getByRole("button", { name: "Create project & start analysis" }),
    ).toBeDisabled();
    expect(
      screen.queryByText("Protected project creation"),
    ).not.toBeInTheDocument();
    expect(
      screen.queryByRole("heading", { name: "Dashboard" }),
    ).not.toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent(
      "Checking your session",
    );
  });

  it.each([
    ["/projects/project/data", "Data"],
    ["/projects/project/api-access", "API access"],
    ["/projects/project/collection-settings", "Collection settings"],
    ["/projects/project/settings", "Project settings"],
    ["/projects/project/analyses/draft", "Review analysis"],
  ])(
    "keeps %s recognizable while checking the session and loading the route",
    (pathname, title) => {
      route.pathname = pathname;
      const view = render(<ProjectsLayout>Private data</ProjectsLayout>);
      expect(
        screen.getByRole("heading", { name: title, level: 1 }),
      ).toBeVisible();
      expect(screen.getByText("Checking your session…")).toBeInTheDocument();
      expect(screen.queryByText("Private data")).not.toBeInTheDocument();
      expect(
        screen.getAllByRole("link", { name: "Dashboard" })[0],
      ).toHaveAttribute("aria-disabled", "true");
      view.rerender(<Loading />);
      expect(
        screen.getByRole("heading", { name: title, level: 1 }),
      ).toBeVisible();
      expect(screen.getByText("Loading project page…")).toBeInTheDocument();
    },
  );
});
