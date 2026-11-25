import { createProjectService } from "@/features/projects/services/projectService";
import { AxiosError, type InternalAxiosRequestConfig } from "axios";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import {
  act,
  fireEvent,
  render,
  screen,
  waitFor,
  within,
} from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { QueryProvider } from "@/shared/providers/QueryProvider";
import { createApiClient } from "@/shared/services/apiClients";
import {
  readCreationAttempt,
  writeCreationAttempt,
} from "../model/projectCreation";
import NewProjectPage from "@/app/projects/new/page";
import ProjectsPage from "@/app/projects/page";

const { adapter, push } = vi.hoisted(() => ({
  adapter: vi.fn(),
  push: vi.fn(),
}));

vi.mock("next/navigation", () => ({ useRouter: () => ({ push }) }));
vi.mock("@/features/projects/model/projectServices", () => ({
  useProjectService: () => createProjectService(createApiClient({ adapter })),
}));
vi.mock("@/features/auth/model/useCurrentAccount", () => ({
  useCurrentAccount: () => ({
    data: { userId: "verified-user", name: "Alex Morgan" },
  }),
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

function app() {
  return (
    <QueryProvider>
      <NewProjectPage />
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
  it("replays the same creation after remount and retries analysis without recreating the project", async () => {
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
      .mockImplementationOnce((config) =>
        response(config, 202, { analysis_id: "a1", job_id: "j1" }),
      );

    const view = render(app());
    fill("Project name", "Public notices");
    fill("Collection purpose", "Track notices");
    fill("Public URL 1", "https://example.test/notices?q=active&page=1");
    fireEvent.click(
      screen.getByRole("button", { name: "Create project & start analysis" }),
    );
    await screen.findByText(
      "We couldn’t confirm project creation. Retry to check the same request.",
    );
    view.unmount();

    render(app());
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
    await waitFor(() =>
      expect(push).toHaveBeenCalledWith("/projects/p1/analyses/a1"),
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
    ]);
    expect(readCreationAttempt(sessionStorage, "verified-user")).toBeNull();
  });

  it("rechecks a draft from a stale project list and resumes the server analysis without another start", async () => {
    adapter.mockReset();
    push.mockReset();
    writeCreationAttempt(sessionStorage, "verified-user", {
      key: "existing-request",
      startedAt: Date.now(),
      projectId: "p1",
      input: {
        name: draftProject.name,
        purpose: draftProject.purpose,
        sourceUrls: ["https://example.test/notices"],
        emailEnabled: false,
      },
    });
    let projectReads = 0;
    adapter.mockImplementation((config: InternalAxiosRequestConfig) => {
      expect(config.method).toBe("get");
      const current = {
        ...draftProject,
        status: "AWAITING_APPROVAL",
        current_analysis_id: "existing-analysis",
      };
      if (config.url === "/control/v1/projects")
        return response(config, 200, {
          projects: [projectReads > 0 ? current : draftProject],
        });
      expect(config.url).toBe("/control/v1/projects/p1");
      projectReads++;
      return response(config, 200, current);
    });
    render(
      <QueryProvider>
        <ProjectsPage />
      </QueryProvider>,
    );
    fireEvent.click(
      await screen.findByRole("button", { name: "Start analysis" }),
    );
    await waitFor(() =>
      expect(push).toHaveBeenCalledWith(
        "/projects/p1/analyses/existing-analysis",
      ),
    );
    expect(
      (await screen.findByRole("link", { name: "Review draft" })).getAttribute(
        "href",
      ),
    ).toBe("/projects/p1/analyses/existing-analysis");
    expect(projectReads).toBe(1);
    expect(readCreationAttempt(sessionStorage, "verified-user")).toBeNull();
  });

  it("opens server-reported tasks and analyses while keeping deleting projects blocked", async () => {
    adapter.mockReset();
    adapter.mockImplementationOnce((config) =>
      response(config, 200, {
        projects: [
          {
            project_id: "p1",
            name: "Public notices",
            purpose: "Collect notices",
            email_enabled: false,
            status: "ANALYZING",
            current_analysis_id: "a1",
            current_job_id: "analysis-job",
          },
          {
            ...draftProject,
            project_id: "p3",
            name: "Active source",
            status: "APPLYING",
            current_job_id: "collection-task",
          },
          { project_id: "p2", name: "Old project", status: "DELETING" },
          { project_id: "p4", name: "Former project", status: "DELETE_FAILED" },
        ],
      }),
    );
    render(
      <QueryProvider>
        <ProjectsPage />
      </QueryProvider>,
    );
    expect(
      await screen.findByRole("link", { name: "View analysis" }),
    ).toHaveAttribute("href", "/projects/p1/analyses/a1");
    const analysisRow = within(
      screen.getByRole("row", { name: /Public notices/ }),
    );
    expect(analysisRow.getAllByRole("link")).toHaveLength(1);
    const activeRow = within(
      screen.getByRole("row", { name: /Active source/ }),
    );
    expect(activeRow.getByText("Applying")).toBeVisible();
    expect(
      activeRow.getByRole("link", { name: "View current task" }),
    ).toHaveAttribute("href", "/projects/p3?job=collection-task");
    expect(screen.getByText("Deleting")).toBeVisible();
    expect(
      screen.getByText("Old project").closest("tr")?.querySelector("a"),
    ).toBeNull();
    const failedRow = within(
      screen.getByRole("row", { name: /Former project/ }),
    );
    expect(failedRow.getByText("Deletion needs review")).toBeVisible();
    expect(failedRow.queryByRole("link")).not.toBeInTheDocument();
    expect(
      screen.getByText(/Cleanup could not finish for some projects/),
    ).toBeVisible();
    adapter.mockImplementationOnce((config: InternalAxiosRequestConfig) => {
      expect(config.method).toBe("get");
      expect(config.url).toBe("/control/v1/projects");
      return response(config, 200, { projects: [draftProject] });
    });
    fireEvent.click(screen.getByRole("button", { name: "Refresh projects" }));
    await waitFor(() =>
      expect(screen.queryByText("Former project")).not.toBeInTheDocument(),
    );
  });

  it.each([
    { status: 503, initial: [], text: "No projects yet", keepRow: false },
    {
      status: 403,
      initial: [draftProject],
      text: draftProject.name,
      keepRow: false,
    },
    {
      status: 503,
      initial: [draftProject],
      text: draftProject.name,
      keepRow: true,
    },
  ])(
    "keeps a failed HTTP $status distinct from previous list data",
    async ({ status, initial, text, keepRow }) => {
      let failed = false;
      adapter.mockReset();
      adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
        expect(config.url).toBe("/control/v1/projects");
        if (failed) {
          throw new AxiosError(
            "List unavailable",
            "ERR_BAD_REQUEST",
            config,
            null,
            await response(config, status, {
              error: {
                code: "PROJECT_LIST_UNAVAILABLE",
                message: "List unavailable",
                details: {},
                retryable: false,
              },
            }),
          );
        }
        return response(config, 200, { projects: initial });
      });
      const cache = new QueryClient({
        defaultOptions: { queries: { retry: false } },
      });
      render(
        <QueryClientProvider client={cache}>
          <ProjectsPage />
        </QueryClientProvider>,
      );
      expect(await screen.findByText(text)).toBeVisible();
      failed = true;
      await act(() =>
        cache.refetchQueries({ queryKey: ["projects"], exact: true }),
      );
      expect(await screen.findByRole("alert")).toHaveTextContent(
        keepRow
          ? "Showing the last loaded list."
          : "We could not load your projects. Please try again.",
      );
      if (keepRow) {
        expect(screen.getByText(text)).toBeVisible();
      } else {
        expect(
          screen.getByRole("heading", { name: "Could not load projects" }),
        ).toBeVisible();
        expect(screen.queryByText(text)).not.toBeInTheDocument();
      }
      failed = false;
      fireEvent.click(screen.getByRole("button", { name: "Try again" }));
      await waitFor(() => expect(screen.queryByRole("alert")).toBeNull());
      expect(screen.getByText(text)).toBeVisible();
    },
  );
});
