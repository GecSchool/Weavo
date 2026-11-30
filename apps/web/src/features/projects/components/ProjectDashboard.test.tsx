import { createCollectionService } from "@/features/projects/services/collectionService";
import { createProjectService } from "@/features/projects/services/projectService";
import { ProjectOverview } from "./ProjectOverview";
import { SourceCollectionDetails } from "./SourceCollectionDetails";
import { CollectionTask } from "./CollectionTask";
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
import { beforeEach, describe, expect, it, vi } from "vitest";
import { QueryProvider } from "@/shared/providers/QueryProvider";
import { createApiClient } from "@/shared/services/apiClients";
import { ProjectActivity } from "./ProjectActivity";
import { ProjectPageWorkspace } from "./ProjectPageWorkspace";

function ProjectDashboardFixture(
  props: Pick<Parameters<typeof ProjectActivity>[0], "projectId" | "view">,
) {
  return (
    <ProjectPageWorkspace projectId={props.projectId} section="Dashboard">
      <ProjectActivity
        {...props}
        overview={<ProjectOverview />}
        source={<SourceCollectionDetails />}
        task={<CollectionTask />}
      />
    </ProjectPageWorkspace>
  );
}

const { adapter, push, viewer } = vi.hoisted(() => ({
  adapter: vi.fn(),
  push: vi.fn(),
  viewer: { userId: "owner" },
}));
vi.mock("@/features/projects/components/ProjectSwitcher", () => ({
  ProjectSwitcher: () => null,
}));

vi.mock("next/navigation", () => ({
  usePathname: () => "/projects/project-1",
  useRouter: () => ({ push }),
}));
vi.mock("@/features/projects/model/collectionServices", () => ({
  useCollectionService: () =>
    createCollectionService(createApiClient({ adapter })),
}));
vi.mock("@/features/projects/model/projectServices", () => ({
  useProjectService: () => createProjectService(createApiClient({ adapter })),
}));
vi.mock("@/features/auth/model/useCurrentAccount", () => ({
  useCurrentAccount: () => ({ data: { name: "Alex", userId: viewer.userId } }),
}));

const now = "2026-11-24T00:00:00Z";
const root = "/control/v1/projects/project";
const sourceUrl = "https://example.test/notices";
const metrics = {
  project_source_id: "notices",
  status: "NEEDS_REVIEW",
  last_success_at: now,
  next_scheduled_at: null,
  duration_ms: 5000,
  list_item_count: 0,
  normal_extracted_record_count: null,
};
const jobSource = { ...metrics, error: { code: "EMPTY_LIST" } };
const project = {
  project_id: "project",
  name: "Public grants",
  purpose: "Track calls",
  status: "ACTIVE",
  email_enabled: true,
  current_analysis_id: null,
  current_job_id: "order",
  last_success_at: now,
  sources: [{ ...metrics, list_url: sourceUrl }],
};

function result(
  status: string,
  sources: unknown[] = [jobSource],
  id = "order",
) {
  return {
    job_id: id,
    job_type: "MANUAL_COLLECTION",
    status,
    created_at: now,
    sources,
  };
}

function response(
  config: InternalAxiosRequestConfig,
  status: number,
  data: unknown,
) {
  return { config, status, statusText: "", headers: {}, data };
}

function contract(handler: (config: InternalAxiosRequestConfig) => unknown) {
  adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
    if (config.url === root) return response(config, 200, project);
    if (config.url === `${root}/schema`)
      return response(config, 200, { schema_version: 1, fields: [] });
    return handler(config);
  });
}

function screenFor(
  view: { jobId?: string; sourceId?: string; analysisId?: string } = {},
) {
  return (
    <QueryProvider>
      <ProjectDashboardFixture projectId="project" view={view} />
    </QueryProvider>
  );
}

describe("project dashboard", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    sessionStorage.clear();
    viewer.userId = "owner";
  });

  it("fills the dashboard values and rows as their responses arrive", async () => {
    const loadProject = Promise.withResolvers<void>();
    const loadSchema = Promise.withResolvers<void>();
    const loadJobs = Promise.withResolvers<void>();
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url === root) {
        await loadProject.promise;
        return response(config, 200, project);
      }
      if (config.url === `${root}/schema`) {
        await loadSchema.promise;
        return response(config, 200, { schema_version: 1, fields: [] });
      }
      await loadJobs.promise;
      return response(config, 200, { jobs: [] });
    });
    render(screenFor());
    const main = within(screen.getByRole("main"));
    expect(screen.getAllByRole("link", { name: "Data" })[0]).toHaveAttribute(
      "href",
      "/projects/project/data",
    );
    expect(main.getByRole("heading", { name: "Dashboard" })).toBeVisible();
    expect(
      main.getByText(
        "Review collection status and pick up where you left off.",
      ),
    ).toBeVisible();
    expect(main.getByText("Last successful update")).toBeVisible();
    const summary = within(
      main.getByRole("region", { name: "Project overview" }),
    );
    const sources = within(main.getByRole("region", { name: "Sources" }));
    const sourcePlaceholders = sources.getAllByRole("listitem", {
      hidden: true,
    });
    expect(sourcePlaceholders.map((row) => row.textContent)).toEqual(["", ""]);
    const tasks = within(main.getByRole("region", { name: "Recent activity" }));
    expect(summary.queryByText("—")).not.toBeInTheDocument();
    expect(
      sources.queryByText("No sources are connected yet."),
    ).not.toBeInTheDocument();
    expect(
      tasks.queryByText("No tasks have been recorded."),
    ).not.toBeInTheDocument();
    expect(
      sources.queryByRole("link", { name: "View details" }),
    ).not.toBeInTheDocument();
    expect(
      tasks.queryByRole("link", { name: "View task" }),
    ).not.toBeInTheDocument();
    expect(main.getByRole("heading", { name: "Sources" })).toBeVisible();
    expect(
      main.getByRole("heading", { name: "Recent activity" }),
    ).toBeVisible();
    expect(main.getByText("Loading project overview…")).toBeInTheDocument();
    expect(
      main.queryByRole("button", { name: "Run collection" }),
    ).not.toBeInTheDocument();

    loadProject.resolve();
    expect(
      await main.findByRole("button", { name: "Run collection" }),
    ).toBeEnabled();
    expect(
      main.queryByText("Loading project overview…"),
    ).not.toBeInTheDocument();
    expect(sources.getByRole("link", { name: "View details" })).toHaveAttribute(
      "href",
      "/projects/project?source=notices",
    );
    expect(sources.getAllByRole("listitem")).toHaveLength(1);
    expect(summary.queryByText("v1")).not.toBeInTheDocument();
    expect(tasks.getByText("Loading tasks…")).toBeInTheDocument();

    loadSchema.resolve();
    expect(await summary.findByText("v1")).toBeVisible();
    expect(tasks.getByText("Loading tasks…")).toBeInTheDocument();

    loadJobs.resolve();
    expect(
      await tasks.findByText("No tasks have been recorded."),
    ).toBeVisible();
    expect(summary.getByText("—")).toBeVisible();
  });

  it.each([
    { currentJob: null, invalidate: false },
    { currentJob: "order", invalidate: true },
  ])(
    "only refreshes downstream data for a completed current task ($currentJob)",
    async ({ currentJob, invalidate }) => {
      const cache = new QueryClient();
      const recordsKey = ["projects", "project", "records"];
      cache.setQueryData(recordsKey, []);
      adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
        if (config.url === root)
          return response(config, 200, {
            ...project,
            current_job_id: currentJob,
          });
        expect(config.url).toBe("/control/v1/jobs/order");
        return response(config, 200, result("SUCCEEDED", []));
      });
      render(
        <QueryClientProvider client={cache}>
          <ProjectDashboardFixture
            projectId="project"
            view={{ jobId: "order" }}
          />
        </QueryClientProvider>,
      );
      await waitFor(() => {
        expect(
          cache.getQueryData(["projects", "project", "job-detail", "order"]),
        ).toMatchObject({ status: "SUCCEEDED" });
        expect(cache.getQueryState(recordsKey)?.isInvalidated).toBe(invalidate);
      });
    },
  );

  it("keeps collection request errors in English when the server sends a localized message", async () => {
    contract((config) => {
      if (config.url === `${root}/jobs`)
        return response(config, 200, { jobs: [] });
      expect(config.url).toBe(`${root}/collect`);
      throw new AxiosError(
        "Rejected",
        "ERR_BAD_REQUEST",
        config,
        null,
        response(config, 403, {
          error: { code: "FORBIDDEN", message: "권한이 없습니다." },
        }),
      );
    });
    render(screenFor());
    fireEvent.click(
      await screen.findByRole("button", { name: "Run collection" }),
    );
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "You don’t have permission to request this job.",
    );
  });

  it("links to the most recent task and explains when its sources need review", async () => {
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url === root)
        return response(config, 200, { ...project, current_job_id: null });
      if (config.url === `${root}/schema`)
        return response(config, 200, { schema_version: 1, fields: [] });
      expect(config.url).toBe(`${root}/jobs`);
      return response(config, 200, {
        jobs: [result("PARTIAL", [jobSource], "latest-run")],
      });
    });
    render(screenFor());
    const activity = within(
      await screen.findByRole("region", { name: "Recent activity" }),
    );
    expect(
      await activity.findByRole("link", { name: "View task details" }),
    ).toHaveAttribute("href", "/projects/project?job=latest-run");
    expect(
      await activity.findByText(/Review the results and next steps/),
    ).toBeVisible();
  });

  it("keeps the unresolved collection issue visible on reentry until recovery is confirmed", async () => {
    let recovered = false;
    const cache = new QueryClient();
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url === root)
        return response(config, 200, {
          ...project,
          sources: [
            {
              ...metrics,
              list_url: sourceUrl,
              status: recovered ? "READY" : "RECOVERING",
            },
          ],
        });
      if (config.url === `${root}/schema`)
        return response(config, 200, { schema_version: 1, fields: [] });
      expect(config.url).toBe(`${root}/jobs`);
      return response(config, 200, {
        jobs: [
          result(
            "SUCCEEDED",
            [
              {
                ...metrics,
                status: recovered ? "SUCCEEDED" : "INGESTING",
                list_item_count: 12,
                normal_extracted_record_count: recovered ? 12 : null,
                error: null,
              },
            ],
            "follow-up",
          ),
          result("FAILED", [jobSource], "empty-run"),
        ],
      });
    });
    const view = (sourceId?: string) => (
      <QueryClientProvider client={cache}>
        <ProjectDashboardFixture projectId="project" view={{ sourceId }} />
      </QueryClientProvider>
    );
    const { rerender } = render(view());
    const attention = within(
      await screen.findByRole("region", { name: "Needs your attention" }),
    );
    expect(
      await attention.findByText("Last reported issue · No list items found"),
    ).toBeVisible();
    expect(attention.getByText("Recovering").parentElement).toHaveTextContent(
      `Recovering · ${sourceUrl}`,
    );
    expect(
      await attention.findByText(
        "The last successful data remains available. Review this source.",
      ),
    ).toBeVisible();
    expect(
      attention.getByRole("link", { name: "Review issue" }),
    ).toHaveAttribute("href", "/projects/project?source=notices");

    rerender(view("notices"));
    expect(
      await screen.findByRole("heading", { name: "No list items found" }),
    ).toBeVisible();
    expect(
      within(screen.getByRole("region", { name: "Source overview" })).getByText(
        "Recovering",
      ),
    ).toBeVisible();

    recovered = true;
    await act(() => cache.invalidateQueries({ queryKey: ["projects"] }));
    expect(
      await screen.findByRole("heading", { name: "Source details" }),
    ).toBeVisible();
    rerender(view());
    await waitFor(() =>
      expect(
        screen.queryByRole("region", { name: "Needs your attention" }),
      ).not.toBeInTheDocument(),
    );
    expect(
      adapter.mock.calls.every(([config]) => config.method === "get"),
    ).toBe(true);
  });

  it("starts analysis from a draft project dashboard with the saved source IDs", async () => {
    let accepted = false;
    const start = vi.fn();
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url === root)
        return response(config, 200, {
          ...project,
          status: accepted ? "ANALYZING" : "DRAFT",
          current_analysis_id: accepted ? "first-analysis" : null,
          current_job_id: null,
        });
      if (config.url === `${root}/jobs`)
        return response(config, 200, { jobs: [] });
      if (config.url === `${root}/schema`)
        throw new AxiosError(
          "No published schema",
          "ERR_BAD_REQUEST",
          config,
          null,
          response(config, 404, {}),
        );
      if (config.url === `${root}/sources`)
        return response(config, 200, { sources: project.sources });
      expect(config.url).toBe(`${root}/analyses`);
      expect(config.method).toBe("post");
      start(JSON.parse(String(config.data)));
      accepted = true;
      return response(config, 202, {
        analysis_id: "first-analysis",
        job_id: "analysis-job",
      });
    });
    render(screenFor());
    const launch = await screen.findByRole("button", {
      name: "Start analysis",
    });
    expect(
      screen.queryByRole("button", { name: "Run collection" }),
    ).not.toBeInTheDocument();
    expect(
      screen.queryByRole("button", { name: "Run now" }),
    ).not.toBeInTheDocument();
    fireEvent.click(launch);
    await waitFor(() =>
      expect(push).toHaveBeenCalledWith(
        "/projects/project/analyses/first-analysis",
      ),
    );
    expect(start).toHaveBeenCalledExactlyOnceWith({
      mode: "initial",
      project_source_ids: ["notices"],
    });
  });

  it("uses the separate collection endpoints and opens the accepted job", async () => {
    contract((config) => {
      if (config.url === `${root}/jobs`)
        return response(config, 200, { jobs: [result("FAILED")] });
      expect(config.method).toBe("post");
      if (config.url === `${root}/collect`)
        return response(config, 202, { job_id: "order" });
      expect(config.url).toBe(`${root}/sources/notices/collect`);
      return response(config, 202, { job_id: "source-order" });
    });
    render(screenFor());
    expect(
      await screen.findByRole("link", { name: "Review issue" }),
    ).toHaveAttribute("href", "/projects/project?source=notices");
    fireEvent.click(screen.getByRole("button", { name: "Run collection" }));
    await waitFor(() =>
      expect(push).toHaveBeenLastCalledWith("/projects/project?job=order"),
    );
    fireEvent.click(screen.getByRole("button", { name: "Run now" }));
    await waitFor(() =>
      expect(push).toHaveBeenLastCalledWith(
        "/projects/project?job=source-order",
      ),
    );
  });

  it.each([
    ["Run collection", `${root}/collect`],
    ["Run now", `${root}/sources/notices/collect`],
  ])(
    "refreshes activity after %s gets a response without a job ID",
    async (action, expectedPath) => {
      let accepted = false;
      const requests: string[] = [];
      contract((config) => {
        if (config.url === `${root}/jobs`) {
          requests.push("GET jobs");
          return response(config, 200, {
            jobs: accepted ? [result("RUNNING", [], "visible-task")] : [],
          });
        }
        expect(config.url).toBe(expectedPath);
        expect(config.method).toBe("post");
        requests.push("POST collect");
        accepted = true;
        return response(config, 202, {});
      });
      render(screenFor());
      expect(
        await screen.findByText("No tasks have been recorded."),
      ).toBeVisible();
      fireEvent.click(screen.getByRole("button", { name: action }));
      expect(await screen.findByRole("alert")).toHaveTextContent(
        "We couldn’t confirm whether collection was requested.",
      );
      expect(
        await screen.findByRole("link", { name: "View task" }),
      ).toHaveAttribute("href", "/projects/project?job=visible-task");
      const refresh = screen.getByRole("button", { name: "Refresh activity" });
      fireEvent.click(refresh);
      await waitFor(() =>
        expect(requests).toEqual([
          "GET jobs",
          "POST collect",
          "GET jobs",
          "GET jobs",
        ]),
      );
      expect(push).not.toHaveBeenCalled();
    },
  );

  it("keeps the source problem visible after an unconfirmed recheck request", async () => {
    const requests: string[] = [];
    contract((config) => {
      if (config.url === `${root}/jobs`) {
        expect(config.params).toEqual({ project_source_id: "notices" });
        requests.push("GET source jobs");
        return response(config, 200, { jobs: [result("FAILED")] });
      }
      expect(config.url).toBe(`${root}/sources/notices/recheck`);
      expect(config.method).toBe("post");
      requests.push("POST recheck");
      throw new AxiosError(
        "Responding server timed out",
        "ECONNABORTED",
        config,
      );
    });
    render(screenFor({ sourceId: "notices" }));
    fireEvent.click(
      await screen.findByRole("button", { name: "Recheck source" }),
    );
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "We couldn’t confirm whether a recheck was requested.",
    );
    expect(
      screen.getByRole("heading", { name: "No list items found" }),
    ).toBeVisible();
    expect(
      screen.queryByRole("link", { name: "View analysis" }),
    ).not.toBeInTheDocument();
    await waitFor(() =>
      expect(requests).toEqual([
        "GET source jobs",
        "POST recheck",
        "GET source jobs",
      ]),
    );
    expect(push).not.toHaveBeenCalled();
  });

  it("keeps tracking a collected job during ingestion and shows the partial result", async () => {
    let requests = 0;
    contract((config) => {
      if (config.url === `${root}/jobs`)
        return response(config, 200, { jobs: [] });
      expect(config.url).toBe("/control/v1/jobs/order");
      expect(config.params).toEqual({ project_id: "project" });
      const pending = requests++ === 0;
      return response(
        config,
        200,
        pending
          ? result("SUCCEEDED", [
              { ...jobSource, status: "INGESTING", error: null },
            ])
          : result("PARTIAL"),
      );
    });
    render(screenFor({ jobId: "order" }));
    expect(await screen.findByText("Ingesting")).toBeVisible();
    expect(
      screen.getByRole("heading", { name: "Task progress" }),
    ).toBeVisible();
    expect(
      await screen.findByRole(
        "heading",
        { name: "Collection results" },
        { timeout: 3000 },
      ),
    ).toBeVisible();
    expect(screen.getByText("Some sources need review")).toBeVisible();
  });

  it("distinguishes the two zero conditions and tracks a recheck by both IDs", async () => {
    contract((config) => {
      if (config.url === `${root}/jobs`) {
        expect(config.params).toEqual({ project_source_id: "notices" });
        const emptyExtraction = {
          ...jobSource,
          list_item_count: 8,
          normal_extracted_record_count: 0,
          error: { code: "EMPTY_EXTRACTION" },
        };
        return response(config, 200, {
          jobs: [
            result("FAILED", [emptyExtraction]),
            result("FAILED", [jobSource], "earlier"),
          ],
        });
      }
      if (config.url === "/control/v1/jobs/recheck-job")
        return response(config, 200, result("WAITING", [], "recheck-job"));
      expect(config.url).toBe(`${root}/sources/notices/recheck`);
      return response(config, 202, {
        job_id: "recheck-job",
        analysis_id: "recheck-analysis",
      });
    });
    const view = render(screenFor({ sourceId: "notices" }));
    expect(
      await screen.findByRole("heading", { name: "No successful extractions" }),
    ).toBeVisible();
    expect(screen.getByRole("link", { name: sourceUrl })).toHaveAttribute(
      "href",
      sourceUrl,
    );
    const [, second, third] = within(screen.getByRole("table")).getAllByRole(
      "row",
    );
    expect(within(second).getByText("8")).toBeVisible();
    expect(within(third).getByText("—")).toBeVisible();
    fireEvent.click(screen.getByRole("button", { name: "Recheck source" }));
    await waitFor(() =>
      expect(push).toHaveBeenCalledWith(
        "/projects/project?job=recheck-job&source=notices&analysis=recheck-analysis",
      ),
    );
    view.rerender(
      screenFor({
        sourceId: "notices",
        jobId: "recheck-job",
        analysisId: "recheck-analysis",
      }),
    );
    expect(await screen.findByText("Recheck · Waiting")).toBeVisible();
    expect(
      screen.getByRole("button", { name: "Recheck requested" }),
    ).toBeDisabled();
    expect(screen.getByRole("link", { name: "View analysis" })).toHaveAttribute(
      "href",
      "/projects/project/analyses/recheck-analysis",
    );
  });

  it("offers a route to manage sources after a collection is rejected for having no active sources", async () => {
    contract((config) => {
      if (config.url === `${root}/jobs`)
        return response(config, 200, { jobs: [] });
      expect(config.url).toBe(`${root}/collect`);
      throw new AxiosError(
        "Conflict",
        "ERR_BAD_REQUEST",
        config,
        null,
        response(config, 409, {
          code: "NO_ACTIVE_SOURCES",
        }),
      );
    });
    render(screenFor());
    fireEvent.click(
      await screen.findByRole("button", { name: "Run collection" }),
    );
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "No active sources",
    );
    expect(
      screen.getByRole("link", { name: "Manage sources" }),
    ).toHaveAttribute("href", "/projects/project/settings");
    expect(push).not.toHaveBeenCalled();
  });

  it("restores a recheck for the same source and signed-in owner after reopening a bare source link", async () => {
    const requests: string[] = [];
    const lookups: string[] = [];
    contract((config) => {
      if (config.url === `${root}/jobs`) {
        const sourceId = (config.params as { project_source_id?: string })
          ?.project_source_id;
        return response(config, 200, {
          jobs: sourceId ? [result("FAILED")] : [],
        });
      }
      if (config.url === `${root}/sources/notices/recheck`) {
        requests.push("notices");
        return response(config, 202, {
          job_id: "recheck-job",
          analysis_id: "recheck-analysis",
        });
      }
      expect(config.url).toBe("/control/v1/jobs/recheck-job");
      expect(config.params).toEqual({ project_id: "project" });
      lookups.push(viewer.userId);
      return response(config, 200, result("WAITING", [], "recheck-job"));
    });
    const initial = render(screenFor({ sourceId: "notices" }));
    fireEvent.click(
      await screen.findByRole("button", { name: "Recheck source" }),
    );
    await waitFor(() =>
      expect(push).toHaveBeenCalledWith(
        "/projects/project?job=recheck-job&source=notices&analysis=recheck-analysis",
      ),
    );
    initial.unmount();
    const reopened = render(screenFor({ sourceId: "notices" }));
    expect(await screen.findByText("Recheck · Waiting")).toBeVisible();
    expect(
      screen.getByRole("button", { name: "Recheck requested" }),
    ).toBeDisabled();
    expect(screen.getByRole("link", { name: "View analysis" })).toHaveAttribute(
      "href",
      "/projects/project/analyses/recheck-analysis",
    );
    reopened.unmount();

    viewer.userId = "other-owner";
    render(screenFor({ sourceId: "notices" }));
    expect(
      await screen.findByRole("button", { name: "Recheck source" }),
    ).toBeEnabled();
    expect(lookups).toContain("owner");
    expect(lookups).not.toContain("other-owner");
    expect(requests).toEqual(["notices"]);
  });
  it("shows the same partial outcome in recent activity and task details when collection succeeded but ingestion failed", async () => {
    const partial = result("SUCCEEDED", [
      {
        ...jobSource,
        status: "FAILED",
        error: { code: "INGESTION_FAILED", message: "Ingestion failed" },
      },
      {
        ...jobSource,
        project_source_id: "other",
        status: "SUCCEEDED",
        list_item_count: 5,
        normal_extracted_record_count: 4,
        error: null,
      },
    ]);
    contract((config) => {
      if (config.url === `${root}/jobs`)
        return response(config, 200, { jobs: [partial] });
      expect(config.url).toBe("/control/v1/jobs/order");
      return response(config, 200, partial);
    });
    const screenView = render(screenFor());
    const activity = await screen.findByRole("region", {
      name: "Recent activity",
    });
    expect(
      await within(activity).findByText(/Some sources need review/),
    ).toBeVisible();
    screenView.rerender(screenFor({ jobId: "order" }));
    await screen.findByRole("heading", { name: "Collection results" });
    const status = screen.getByRole("region", { name: "Task status" });
    expect(within(status).getByText("Some sources need review")).toBeVisible();
    const sources = screen.getByRole("region", { name: "Source results" });
    expect(within(sources).getByText("Ingestion failed")).toBeVisible();
    expect(within(sources).getByText(/Successful extractions 4/)).toBeVisible();
  });

  it("keeps the source issue actionable when a prior recheck job is unavailable", async () => {
    contract((config) => {
      if (config.url === `${root}/jobs`)
        return response(config, 200, { jobs: [result("FAILED")] });
      expect(config.url).toBe("/control/v1/jobs/old-job");
      throw new AxiosError(
        "Job unavailable",
        "ERR_BAD_REQUEST",
        config,
        null,
        response(config, 404, {}),
      );
    });
    render(
      screenFor({
        sourceId: "notices",
        jobId: "old-job",
        analysisId: "old-analysis",
      }),
    );
    expect(
      await screen.findByText("We couldn’t verify the recheck status."),
    ).toBeVisible();
    expect(
      await screen.findByRole("heading", { name: "No list items found" }),
    ).toBeVisible();
    expect(
      screen.getByRole("button", { name: "Recheck source" }),
    ).toBeEnabled();
  });

  it("distinguishes a finished recheck analysis from a resolved collection issue", async () => {
    contract((config) => {
      if (config.url === `${root}/jobs`)
        return response(config, 200, { jobs: [result("FAILED")] });
      expect(config.url).toBe("/control/v1/jobs/recheck-job");
      return response(config, 200, result("SUCCEEDED", [], "recheck-job"));
    });
    render(
      screenFor({
        sourceId: "notices",
        jobId: "recheck-job",
        analysisId: "recheck-analysis",
      }),
    );
    expect(
      await screen.findByText("Recheck · Analysis finished"),
    ).toBeVisible();
    expect(
      screen.getByRole("heading", { name: "No list items found" }),
    ).toBeVisible();
    expect(
      screen.getByText(/Follow the latest collection results/),
    ).toBeVisible();
  });

  it("keeps the known issue while a newer collection is pending or failed and links the latest actual collection", async () => {
    let state = "INGESTING";
    contract((config) => {
      if (config.url === `${root}/jobs`) {
        expect(config.params).toEqual({ project_source_id: "notices" });
        const followup = {
          ...jobSource,
          status: state,
          list_item_count: 8,
          normal_extracted_record_count: state === "SUCCEEDED" ? 8 : null,
          error: null,
        };
        return response(config, 200, {
          jobs: [
            result(
              state === "FAILED" ? "FAILED" : "SUCCEEDED",
              [followup],
              "follow-up",
            ),
            result("FAILED", [jobSource], "earlier"),
          ],
        });
      }
      throw new Error("Unexpected request");
    });
    const cache = new QueryClient();
    render(
      <QueryClientProvider client={cache}>
        <ProjectDashboardFixture
          projectId="project"
          view={{ sourceId: "notices" }}
        />
      </QueryClientProvider>,
    );
    expect(
      await screen.findByRole("heading", { name: "No list items found" }),
    ).toBeVisible();
    const latest = screen.getByRole("region", { name: "Latest collection" });
    expect(within(latest).getByText("8")).toBeVisible();
    expect(within(latest).getByText("—")).toBeVisible();
    expect(
      within(latest).getByRole("link", { name: "View latest collection" }),
    ).toHaveAttribute("href", "/projects/project?job=follow-up");
    const refresh = () =>
      act(() =>
        cache.refetchQueries({
          queryKey: ["projects", "project", "jobs", "notices"],
          exact: true,
        }),
      );
    state = "FAILED";
    await refresh();
    expect(
      screen.getByRole("heading", { name: "No list items found" }),
    ).toBeVisible();
    state = "SUCCEEDED";
    await refresh();
    expect(
      await screen.findByRole("heading", { name: "Source details" }),
    ).toBeVisible();
    expect(
      screen.queryByRole("button", { name: "Recheck source" }),
    ).not.toBeInTheDocument();
  });

  it("shows complete when source ingestion succeeds after a collection-level no-change result", async () => {
    contract((config) => {
      if (config.url === `${root}/jobs`)
        return response(config, 200, { jobs: [] });
      expect(config.url).toBe("/control/v1/jobs/order");
      return response(
        config,
        200,
        result("NO_CHANGE", [
          {
            ...jobSource,
            status: "SUCCEEDED",
            error: null,
            list_item_count: 3,
            normal_extracted_record_count: 3,
          },
        ]),
      );
    });
    render(screenFor({ jobId: "order" }));
    await screen.findByRole("heading", { name: "Collection results" });
    const task = screen.getByRole("region", { name: "Task status" });
    expect(await within(task).findByText("Complete")).toBeVisible();
    expect(within(task).queryByText("No new data")).not.toBeInTheDocument();
  });

  it.each([403, 404])(
    "removes source details and recheck actions when history is denied with HTTP %s",
    async (deniedStatus) => {
      let historyStatus = 200;
      const observed = new Set<string | undefined>();
      contract((config) => {
        observed.add(config.method);
        expect(config.url).toBe(`${root}/jobs`);
        expect(config.params).toEqual({ project_source_id: "notices" });
        if (historyStatus === 200)
          return response(config, 200, { jobs: [result("FAILED")] });
        throw new AxiosError(
          "Source unavailable",
          "ERR_BAD_REQUEST",
          config,
          null,
          response(config, historyStatus, {}),
        );
      });
      const cache = new QueryClient({
        defaultOptions: { queries: { retry: false } },
      });
      render(
        <QueryClientProvider client={cache}>
          <ProjectDashboardFixture
            projectId="project"
            view={{ sourceId: "notices" }}
          />
        </QueryClientProvider>,
      );
      const refresh = () =>
        act(() =>
          cache.refetchQueries({
            queryKey: ["projects", "project", "jobs", "notices"],
            exact: true,
          }),
        );
      expect(
        await screen.findByRole("button", { name: "Recheck source" }),
      ).toBeEnabled();
      historyStatus = 503;
      await refresh();
      expect(
        await screen.findByText(/last loaded collection summary/),
      ).toBeVisible();
      expect(screen.getByRole("link", { name: sourceUrl })).toBeVisible();
      expect(
        screen.getByRole("button", { name: "Recheck source" }),
      ).toBeDisabled();

      historyStatus = deniedStatus;
      await refresh();
      expect(
        await screen.findByRole("heading", { name: "Source unavailable" }),
      ).toBeVisible();
      expect(screen.getByRole("alert")).toHaveTextContent(
        "This source is unavailable in this project.",
      );
      expect(screen.queryByText("No list items found")).not.toBeInTheDocument();
      expect(
        screen.queryByRole("link", { name: sourceUrl }),
      ).not.toBeInTheDocument();
      expect(
        screen.queryByRole("button", { name: "Recheck source" }),
      ).not.toBeInTheDocument();
      expect(
        screen.queryByRole("region", { name: "Latest collection" }),
      ).not.toBeInTheDocument();

      historyStatus = 200;
      fireEvent.click(screen.getByRole("button", { name: "Try again" }));
      expect(
        await screen.findByRole("button", { name: "Recheck source" }),
      ).toBeEnabled();
      expect(observed).toEqual(new Set(["get"]));
    },
  );
  it("restores the active recheck on a fresh source tab and keeps the issue independently of history", async () => {
    const cache = new QueryClient();
    let current = {
      job_id: "recheck-job",
      analysis_id: "recheck-analysis",
    } as {
      job_id: string;
      analysis_id: string;
    } | null;
    const queriedJobs: string[] = [];
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url === root)
        return response(config, 200, {
          ...project,
          current_job_id: "another-source-job",
          current_analysis_id: "another-draft",
          sources: [
            {
              ...metrics,
              list_url: sourceUrl,
              current_issue: { code: "EMPTY_LIST", recheck_allowed: true },
              current_recheck: current,
            },
          ],
        });
      if (config.url === `${root}/schema`)
        return response(config, 200, { schema_version: 1, fields: [] });
      if (config.url === `${root}/jobs`)
        return response(config, 200, { jobs: [] });
      if (config.url === "/control/v1/jobs/recheck-job") {
        queriedJobs.push(config.url);
        return response(config, 200, result("SUCCEEDED", [], "recheck-job"));
      }
      throw new Error(`Unexpected request ${config.url}`);
    });
    render(
      <QueryClientProvider client={cache}>
        <ProjectDashboardFixture
          projectId="project"
          view={{ sourceId: "notices" }}
        />
      </QueryClientProvider>,
    );
    await waitFor(() => expect(queriedJobs).not.toHaveLength(0));
    expect(
      await screen.findByText("Recheck · Analysis finished"),
    ).toBeVisible();
    expect(screen.getByText("No collections yet.")).toBeVisible();
    expect(
      screen.getByRole("button", { name: "Recheck requested" }),
    ).toBeDisabled();
    expect(screen.getByRole("link", { name: "View analysis" })).toHaveAttribute(
      "href",
      "/projects/project/analyses/recheck-analysis",
    );
    current = null;
    await act(() =>
      cache.invalidateQueries({ queryKey: ["projects", "project", "detail"] }),
    );
    expect(
      await screen.findByRole("heading", { name: "No list items found" }),
    ).toBeVisible();
    expect(
      screen.getByRole("button", { name: "Recheck source" }),
    ).toBeEnabled();
  });

  it("shows a held source removal and the confirmed active API on the approved task", async () => {
    contract((config) => {
      expect(config.url).toBe("/control/v1/jobs/order");
      return response(config, 200, {
        ...result("PARTIAL"),
        change_result: {
          kind: "SOURCE_CHANGE",
          state: "HELD",
          active_schema_version: 1,
          deletion_held: true,
        },
      });
    });
    render(screenFor({ jobId: "order" }));
    expect(
      await screen.findByRole("heading", { name: "Change application" }),
    ).toBeVisible();
    expect(screen.getByText("Application on hold")).toBeVisible();
    expect(screen.getByText("Active API v1")).toBeVisible();
    expect(screen.getByText(/Source removal is on hold/)).toBeVisible();
    expect(
      screen.queryByText(/Manual requests do not change/),
    ).not.toBeInTheDocument();
  });
  it("does not navigate when a collection request is accepted after its page unmounts", async () => {
    const release = Promise.withResolvers<void>();
    const sent = vi.fn();
    contract(async (config) => {
      if (config.url === `${root}/jobs`)
        return response(config, 200, { jobs: [] });
      expect(config.url).toBe(`${root}/collect`);
      sent();
      await release.promise;
      return response(config, 202, { job_id: "delayed-job" });
    });
    const view = render(screenFor());
    fireEvent.click(
      await screen.findByRole("button", { name: "Run collection" }),
    );
    await waitFor(() => expect(sent).toHaveBeenCalledOnce());
    view.rerender(<h1>Another page</h1>);
    expect(screen.getByRole("heading", { name: "Another page" })).toBeVisible();
    expect(push).not.toHaveBeenCalled();
    await act(async () => {
      release.resolve();
    });
    expect(push).not.toHaveBeenCalled();
  });

  it("opens a historical recheck twice without invalidating current records", async () => {
    const cache = new QueryClient();
    const recordsKey = ["projects", "project", "records", 1, "probe"];
    cache.setQueryData(recordsKey, []);
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url === root)
        return response(config, 200, {
          ...project,
          current_job_id: null,
          sources: [
            {
              ...metrics,
              list_url: sourceUrl,
              current_issue: { code: "EMPTY_LIST", recheck_allowed: true },
              current_recheck: null,
            },
          ],
        });
      if (config.url === `${root}/schema`)
        return response(config, 200, { schema_version: 1, fields: [] });
      if (config.url === `${root}/jobs`)
        return response(config, 200, { jobs: [] });
      expect(config.url).toBe("/control/v1/jobs/older-recheck");
      return response(config, 200, result("SUCCEEDED", [], "older-recheck"));
    });
    const show = () =>
      render(
        <QueryClientProvider client={cache}>
          <ProjectDashboardFixture
            projectId="project"
            view={{
              sourceId: "notices",
              jobId: "older-recheck",
              analysisId: "older-analysis",
            }}
          />
        </QueryClientProvider>,
      );
    const first = show();
    expect(
      await screen.findByText("Recheck · Analysis finished"),
    ).toBeVisible();
    expect(cache.getQueryState(recordsKey)?.isInvalidated).toBe(false);
    first.unmount();
    cache.setQueryData(recordsKey, []);
    expect(cache.getQueryState(recordsKey)?.isInvalidated).toBe(false);
    show();
    expect(
      await screen.findByText("Recheck · Analysis finished"),
    ).toBeVisible();
    expect(cache.getQueryState(recordsKey)?.isInvalidated).toBe(false);
  });
});
