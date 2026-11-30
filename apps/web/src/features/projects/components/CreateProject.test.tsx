import { createProjectService } from "@/features/projects/services/projectService";
import { AxiosError, type InternalAxiosRequestConfig } from "axios";
import {
  fireEvent,
  render,
  screen,
  waitFor,
  within,
} from "@testing-library/react";
import {
  afterAll,
  beforeAll,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from "vitest";
import { QueryProvider } from "@/shared/providers/QueryProvider";
import { createApiClient } from "@/shared/services/apiClients";
import { readCreationAttempt } from "../model/projectCreation";
import { useCurrentAccount } from "@/features/auth/model/useCurrentAccount";
import NewProjectPage from "@/app/projects/new/page";
import { ProjectCreationProgressBoundary } from "./ProjectCreationProgressBoundary";

const { adapter, push, route } = vi.hoisted(() => ({
  adapter: vi.fn(),
  push: vi.fn(),
  route: { pathname: "/projects/new" },
}));

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push }),
  usePathname: () => route.pathname,
}));
vi.mock("@/features/projects/model/projectServices", () => ({
  useProjectService: () => createProjectService(createApiClient({ adapter })),
}));
vi.mock("@/features/auth/model/useCurrentAccount", () => ({
  useCurrentAccount: vi.fn(() => ({
    data: { userId: "verified-user", name: "Alex Morgan" },
  })),
}));

async function response(
  config: InternalAxiosRequestConfig,
  status: number,
  data: unknown,
) {
  return { config, status, data, headers: {}, statusText: "" };
}

function noResponse(config: InternalAxiosRequestConfig) {
  throw new AxiosError("Connection lost", "ERR_NETWORK", config);
}

function app(page = <NewProjectPage />) {
  return (
    <QueryProvider>
      <ProjectCreationProgressBoundary>{page}</ProjectCreationProgressBoundary>
    </QueryProvider>
  );
}

function fill(label: string, value: string) {
  fireEvent.change(screen.getByLabelText(label, { exact: true }), {
    target: { value },
  });
}

const draftProject = {
  project_id: "p1",
  name: "Public notices",
  purpose: "Collect notices",
  email_enabled: false,
  status: "DRAFT",
  current_analysis_id: null,
  current_job_id: null,
  sources: [],
};

describe("project screens", () => {
  beforeAll(() => {
    Object.defineProperties(HTMLDialogElement.prototype, {
      showModal: {
        configurable: true,
        value(this: HTMLDialogElement) {
          this.open = true;
        },
      },
      close: {
        configurable: true,
        value(this: HTMLDialogElement) {
          this.open = false;
        },
      },
    });
  });

  beforeEach(() => {
    route.pathname = "/projects/new";
  });

  afterAll(() => {
    Reflect.deleteProperty(HTMLDialogElement.prototype, "showModal");
    Reflect.deleteProperty(HTMLDialogElement.prototype, "close");
  });
  it("completes a source on blur and anchors feedback to a duplicate field", () => {
    sessionStorage.clear();
    adapter.mockClear();
    render(app());
    const url = screen.getByLabelText("Public URL 1");
    expect(url).not.toHaveAttribute("aria-invalid");
    fill("Project name", "Notices");
    fill("Collection purpose", "Track notices");
    fill("Public URL 1", "example.test");
    expect(url).toHaveValue("example.test");
    fireEvent.blur(url);
    expect(url).toHaveValue("https://example.test");
    fireEvent.click(screen.getByRole("button", { name: "Add another URL" }));
    fill("Public URL 2", "https://example.test/");
    fireEvent.click(
      screen.getByRole("button", { name: "Create project & start analysis" }),
    );
    const duplicate = screen.getByLabelText("Public URL 2");
    expect(duplicate).toHaveAttribute("aria-invalid", "true");
    expect(duplicate).toHaveAccessibleDescription(
      "This URL is already listed.",
    );
    expect(screen.getByRole("alert")).toHaveClass(
      "motion-safe:animate-fade-in",
    );
    expect(url).not.toHaveAttribute("aria-invalid");
    fill("Public URL 2", "example.test/another-page");
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    expect(duplicate).not.toHaveAttribute("aria-invalid");
    expect(adapter).not.toHaveBeenCalled();
  });

  it("keeps the creation form visible and inert while loading the account", () => {
    vi.mocked(useCurrentAccount).mockReturnValueOnce({
      isPending: true,
    } as ReturnType<typeof useCurrentAccount>);
    render(app());
    expect(
      screen.getByRole("heading", { name: "Create a project" }),
    ).toBeVisible();
    expect(screen.getByRole("status")).toHaveTextContent(
      "Loading your account",
    );
    expect(screen.getByLabelText("Project name")).toBeDisabled();
    expect(screen.getByLabelText("Public URL 1")).toBeDisabled();
    expect(
      screen.getByRole("checkbox", { name: "Email me when action is needed" }),
    ).toBeDisabled();
    expect(
      screen.getByRole("button", { name: "Create project & start analysis" }),
    ).toBeDisabled();
  });

  it("replays the same creation after remount and retries analysis without recreating the project", async () => {
    const accepted = Promise.withResolvers<void>();
    const completed = Promise.withResolvers<void>();
    adapter.mockReset();
    push.mockReset();
    sessionStorage.clear();
    adapter
      .mockImplementationOnce(noResponse)
      .mockImplementationOnce((config) =>
        response(config, 201, { project_id: "p1" }),
      )
      .mockImplementationOnce((config) => response(config, 200, draftProject))
      .mockImplementationOnce((config) =>
        response(config, 200, {
          sources: [
            {
              project_source_id: "s1",
              list_url: "https://example.test/notices",
              status: "PENDING",
              last_success_at: null,
              next_scheduled_at: null,
              duration_ms: null,
              list_item_count: null,
              normal_extracted_record_count: null,
            },
          ],
        }),
      )
      .mockImplementationOnce(noResponse)
      .mockImplementationOnce((config) => response(config, 200, draftProject))
      .mockImplementationOnce((config) =>
        response(config, 200, {
          sources: [
            {
              project_source_id: "s1",
              list_url: "https://example.test/notices",
              status: "PENDING",
              last_success_at: null,
              next_scheduled_at: null,
              duration_ms: null,
              list_item_count: null,
              normal_extracted_record_count: null,
            },
          ],
        }),
      )
      .mockImplementationOnce(async (config) => {
        await accepted.promise;
        return response(config, 202, { analysis_id: "a1", job_id: "j1" });
      })
      .mockImplementationOnce((config) =>
        response(config, 200, { analysis_id: "a1", status: "RUNNING" }),
      )
      .mockImplementationOnce(async (config) => {
        await completed.promise;
        return response(config, 200, { analysis_id: "a1", status: "READY" });
      });

    const view = render(app());
    fill("Project name", "Public notices");
    fill("Collection purpose", "Track notices");
    fill("Public URL 1", "example.test/notices?q=active&page=1");
    fireEvent.click(
      screen.getByRole("button", { name: "Create project & start analysis" }),
    );
    await screen.findByText(
      "We couldn’t confirm project creation. Retry to check the same request.",
    );
    view.unmount();

    const retryView = render(app());
    fireEvent.click(screen.getByRole("button", { name: "Retry creation" }));
    await screen.findByText(/Your project was created/);
    expect(
      screen.getByRole("heading", { level: 1, name: "Project created" }),
    ).toBeInTheDocument();
    const [first, repeated] = adapter.mock.calls.map(
      ([config]) => config as InternalAxiosRequestConfig,
    );
    expect(first.headers.get("Idempotency-Key")).toBe(
      repeated.headers.get("Idempotency-Key"),
    );
    expect(first.data).toBe(repeated.data);
    expect(JSON.parse(String(repeated.data)).source_urls).toEqual([
      "https://example.test/notices?q=active&page=1",
    ]);
    expect(
      readCreationAttempt(sessionStorage, "verified-user")?.projectId,
    ).toBe("p1");

    fireEvent.click(
      screen.getByRole("button", { name: "Start analysis again" }),
    );
    const dialog = await screen.findByRole("dialog", {
      name: "Starting analysis…",
    });
    expect(dialog).toHaveAttribute("open");
    expect(
      screen.getByRole("button", { name: "Start analysis again" }),
    ).toBeDisabled();
    const cancel = new Event("cancel", { cancelable: true });
    fireEvent(dialog, cancel);
    expect(cancel.defaultPrevented).toBe(true);
    accepted.resolve();
    const analyzing = await screen.findByRole("dialog", {
      name: "Analysis in progress",
    });
    expect(analyzing).toBe(dialog);
    expect(analyzing).toHaveAttribute("open");
    expect(
      within(analyzing).getByRole("button", { name: "Back to dashboard" }),
    ).toBeEnabled();
    expect(push).not.toHaveBeenCalled();
    completed.resolve();
    await waitFor(
      () => expect(push).toHaveBeenCalledWith("/projects/p1/analyses/a1"),
      { timeout: 3500 },
    );
    expect(adapter.mock.calls.map(([request]) => request.url)).toEqual([
      "/control/v1/projects",
      "/control/v1/projects",
      "/control/v1/projects/p1",
      "/control/v1/projects/p1/sources",
      "/control/v1/projects/p1/analyses",
      "/control/v1/projects/p1",
      "/control/v1/projects/p1/sources",
      "/control/v1/projects/p1/analyses",
      "/control/v1/projects/p1/analyses/a1",
      "/control/v1/projects/p1/analyses/a1",
    ]);
    expect(readCreationAttempt(sessionStorage, "verified-user")).toBeNull();
    expect(dialog).toHaveAttribute("open");
    expect(
      screen.queryByText("Opening your analysis."),
    ).not.toBeInTheDocument();

    route.pathname = "/projects/p1/analyses/a1";
    retryView.rerender(app(<h1>Review analysis</h1>));
    expect(dialog).toBeInTheDocument();
    expect(dialog).not.toHaveAttribute("open");
    expect(
      screen.getByRole("heading", { name: "Review analysis" }),
    ).toBeVisible();
  });
});
