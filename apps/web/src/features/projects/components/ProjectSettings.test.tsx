import { createCollectionService } from "@/features/projects/services/collectionService";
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
import CollectionSettingsPage from "@/app/projects/[projectId]/collection-settings/page";
import ProjectSettingsPage from "@/app/projects/[projectId]/settings/page";

const { adapter, navigator } = vi.hoisted(() => ({
  adapter: vi.fn(),
  navigator: { push: vi.fn(), replace: vi.fn() },
}));
vi.mock("@/features/projects/components/ProjectSwitcher", () => ({
  ProjectSwitcher: () => null,
}));

vi.mock("next/navigation", () => ({
  usePathname: () => "/projects/project-1/settings",
  useRouter: () => navigator,
}));
vi.mock("@/features/projects/model/collectionServices", () => ({
  useCollectionService: () =>
    createCollectionService(createApiClient({ adapter })),
}));
vi.mock("@/features/projects/model/projectServices", () => ({
  useProjectService: () => createProjectService(createApiClient({ adapter })),
}));
vi.mock("@/features/auth/model/AuthProvider", () => ({
  useAuthRuntime: () => ({
    session: { ticket: () => ({ generation: 1, accessToken: "test" }) },
  }),
}));
vi.mock("@/features/auth/model/useCurrentAccount", () => ({
  useCurrentAccount: () => ({ data: { name: "Alex" } }),
}));

const path = "/control/v1/projects/project";
const current = {
  project_id: "project",
  name: "Old name",
  purpose: "Track grants",
  status: "ACTIVE",
  email_enabled: true,
  current_analysis_id: null,
  current_job_id: null,
  sources: [
    {
      project_source_id: "source",
      list_url: "https://example.test/grants",
      status: "ACTIVE",
      last_success_at: null,
      next_scheduled_at: null,
      duration_ms: null,
      list_item_count: null,
      normal_extracted_record_count: null,
    },
  ],
};

function response(
  config: InternalAxiosRequestConfig,
  status: number,
  data: unknown,
) {
  return { config, status, statusText: "", headers: {}, data };
}

const params = Promise.resolve({ projectId: "project" });
const [settings, settingsWithSource, collectionSettings] = await Promise.all([
  ProjectSettingsPage({ params, searchParams: Promise.resolve({}) }),
  ProjectSettingsPage({
    params,
    searchParams: Promise.resolve({ source: "source" }),
  }),
  CollectionSettingsPage({ params, searchParams: Promise.resolve({}) }),
]);

async function findEnabledDeleteButton() {
  return waitFor(() => {
    const button = screen.getByRole("button", { name: "Delete project" });
    expect(button).toBeEnabled();
    return button;
  });
}

describe("project and collection settings", () => {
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
  afterAll(() => {
    Reflect.deleteProperty(HTMLDialogElement.prototype, "showModal");
    Reflect.deleteProperty(HTMLDialogElement.prototype, "close");
  });
  beforeEach(() => vi.clearAllMocks());

  it("does not claim an active API before the first publication", async () => {
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url === `${path}/schema`) {
        throw new AxiosError(
          "Unpublished",
          "ERR_BAD_REQUEST",
          config,
          null,
          response(config, 404, {}),
        );
      }
      return response(config, 200, current);
    });
    render(<QueryProvider>{collectionSettings}</QueryProvider>);
    expect(
      await screen.findByText(
        "This project does not have a published API yet.",
      ),
    ).toBeVisible();
    expect(
      screen.queryByText(/active API stays available/),
    ).not.toBeInTheDocument();
    expect(
      screen.getByRole("button", { name: "Start changes" }),
    ).toBeDisabled();
  });

  it("keeps an unsubmitted deletion confirmation closed after the project read recovers", async () => {
    let unavailable = false;
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) =>
      unavailable
        ? Promise.reject(
            new AxiosError(
              "Down",
              "ERR_BAD_RESPONSE",
              config,
              undefined,
              response(config, 503, {}),
            ),
          )
        : response(config, 200, current),
    );
    const cache = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });
    render(
      <QueryClientProvider client={cache}>{settings}</QueryClientProvider>,
    );
    fireEvent.click(await findEnabledDeleteButton());
    expect(await screen.findByRole("alertdialog")).toBeVisible();
    unavailable = true;
    await act(() =>
      cache.invalidateQueries({
        queryKey: ["projects", "project", "detail"],
        exact: true,
      }),
    );
    expect(
      await screen.findByRole("button", { name: "Try again" }),
    ).toBeVisible();
    unavailable = false;
    fireEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(await findEnabledDeleteButton()).toBeVisible();
    expect(screen.queryByRole("alertdialog")).not.toBeInTheDocument();
  });

  it("updates the project name in both caches before the response and rolls it back on rejection", async () => {
    const save = Promise.withResolvers<ReturnType<typeof response>>();
    const cache = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });
    cache.setQueryData(["projects"], [{ id: "project", name: current.name }]);
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) =>
      config.method === "patch" ? save.promise : response(config, 200, current),
    );
    render(
      <QueryClientProvider client={cache}>{settings}</QueryClientProvider>,
    );
    const input = await screen.findByLabelText("Project name");
    fireEvent.change(input, { target: { value: "Pending name" } });
    fireEvent.click(screen.getByRole("button", { name: "Save name" }));
    await waitFor(() => {
      expect(
        cache.getQueryData(["projects", "project", "detail"]),
      ).toMatchObject({ name: "Pending name" });
      expect(cache.getQueryData(["projects"])).toEqual([
        { id: "project", name: "Pending name" },
      ]);
    });
    save.reject(
      new AxiosError("Rejected", "ERR_BAD_REQUEST", undefined, undefined, {
        data: {
          error: {
            code: "INVALID_NAME",
            message: "프로젝트 이름을 확인하세요.",
          },
        },
        status: 422,
        statusText: "",
        headers: {},
        config: {} as InternalAxiosRequestConfig,
      }),
    );
    expect(
      await screen.findByText("Check the project name and try again."),
    ).toBeVisible();
    await waitFor(() => {
      expect(
        cache.getQueryData(["projects", "project", "detail"]),
      ).toMatchObject({ name: current.name });
      expect(cache.getQueryData(["projects"])).toEqual([
        { id: "project", name: current.name },
      ]);
    });
    expect(input).toHaveValue("Pending name");
    expect(input).toHaveAttribute("aria-invalid", "true");
    expect(input).toHaveAccessibleDescription(
      "Check the project name and try again.",
    );
    fireEvent.change(input, { target: { value: "Updated name" } });
    expect(input).not.toHaveAttribute("aria-invalid");
    expect(input).not.toHaveAccessibleDescription();
  });

  it("clears cached project data and cancels old reads before returning to the owner list", async () => {
    const cache = new QueryClient();
    const recordKey = ["projects", "project", "records", 1];
    const otherKey = ["projects", "another", "schema"];
    const lateKey = ["projects", "project", "analysis", "draft"];
    const read = Promise.withResolvers<string>();
    const outstanding = cache
      .fetchQuery({ queryKey: lateKey, queryFn: () => read.promise })
      .catch(() => undefined);
    cache.setQueryData(recordKey, ["previously loaded record"]);
    cache.setQueryData(otherKey, ["unrelated schema"]);
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      expect(config.url).toBe(path);
      return config.method === "delete"
        ? response(config, 202, { job_id: "delete-job" })
        : response(config, 200, current);
    });
    render(
      <QueryClientProvider client={cache}>{settings}</QueryClientProvider>,
    );
    fireEvent.click(await findEnabledDeleteButton());
    fireEvent.click(
      within(await screen.findByRole("alertdialog")).getByRole("button", {
        name: "Delete project",
      }),
    );
    await waitFor(() =>
      expect(navigator.replace).toHaveBeenCalledExactlyOnceWith("/dashboard"),
    );
    read.resolve("older draft");
    await outstanding;

    expect(cache.getQueryData(recordKey)).toBeUndefined();
    expect(cache.getQueryState(lateKey)).toBeUndefined();
    expect(cache.getQueryData(otherKey)).toEqual(["unrelated schema"]);
  });

  it("saves name and notifications independently and sends deletion only after confirmation", async () => {
    let project = current;
    const patchBodies: unknown[] = [];
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      expect(config.url).toBe(path);
      if (config.method === "patch") {
        const input = JSON.parse(String(config.data));
        patchBodies.push(input);
        project = { ...project, ...input };
      }
      if (config.method === "delete") {
        expect(config.params).toEqual({ confirm: true });
        return response(config, 202, { job_id: "delete-job" });
      }
      return response(config, 200, project);
    });
    render(<QueryProvider>{settings}</QueryProvider>);
    const name = await screen.findByLabelText("Project name");
    expect(screen.getByText("Track grants")).toBeVisible();
    fireEvent.change(name, { target: { value: "New name" } });
    fireEvent.click(screen.getByRole("button", { name: "Save name" }));
    expect(await screen.findByText("Project name saved.")).toBeVisible();
    fireEvent.click(
      screen.getByRole("checkbox", { name: "Email me when action is needed" }),
    );
    fireEvent.click(screen.getByRole("button", { name: "Save notifications" }));
    expect(
      await screen.findByText("Notification preference saved."),
    ).toBeVisible();
    expect(patchBodies).toEqual([
      { name: "New name" },
      { email_enabled: false },
    ]);
    fireEvent.click(screen.getByRole("button", { name: "Delete project" }));
    const confirm = await screen.findByRole("alertdialog");
    expect(navigator.replace).not.toHaveBeenCalled();
    fireEvent.click(
      within(confirm).getByRole("button", { name: "Delete project" }),
    );
    await waitFor(() =>
      expect(navigator.replace).toHaveBeenCalledWith("/dashboard"),
    );
  });

  it("reads the current configuration and sends a schema revision for its source IDs", async () => {
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url === `${path}/schema`)
        return response(config, 200, { schema_version: 2, fields: [] });
      if (config.url === `${path}/analyses`) {
        expect(config.method).toBe("post");
        expect(JSON.parse(String(config.data))).toEqual({
          project_source_ids: ["source"],
          mode: "schema_revision",
        });
        return response(config, 202, {
          analysis_id: "draft",
          job_id: "analysis-job",
        });
      }
      expect(config.url).toBe(path);
      return response(config, 200, current);
    });
    render(<QueryProvider>{collectionSettings}</QueryProvider>);
    expect(await screen.findByText("v2")).toBeVisible();
    fireEvent.click(screen.getByRole("button", { name: "Start changes" }));
    await waitFor(() =>
      expect(navigator.push).toHaveBeenCalledWith(
        "/projects/project/analyses/draft",
      ),
    );
  });

  it.each(["schema_revision", "source_attachment"] as const)(
    "opens the server's %s draft after losing the creation response",
    async (mode) => {
      const collection = mode === "schema_revision";
      let accepted = false;
      const requests: string[] = [];
      adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
        if (config.url === `${path}/schema`)
          return response(config, 200, { schema_version: 2, fields: [] });
        if (config.url === `${path}/analyses`) {
          requests.push("POST");
          expect(JSON.parse(String(config.data))).toEqual({
            project_source_ids: collection ? ["source"] : [],
            mode,
          });
          accepted = true;
          throw new AxiosError("Response lost", "ERR_NETWORK", config);
        }
        expect(config.url).toBe(path);
        requests.push("GET");
        return response(config, 200, {
          ...current,
          current_analysis_id: accepted ? "accepted-draft" : null,
        });
      });
      render(
        <QueryProvider>
          {collection ? collectionSettings : settingsWithSource}
        </QueryProvider>,
      );
      const enter = await waitFor(() => {
        const button = screen.getByRole("button", {
          name: collection ? "Start changes" : "Manage sources",
        });
        expect(button).toBeEnabled();
        return button;
      });
      fireEvent.click(enter);
      await waitFor(() =>
        expect(navigator.push).toHaveBeenCalledWith(
          `/projects/project/analyses/accepted-draft${collection ? "" : "?source=source"}`,
        ),
      );
      expect(requests.filter((method) => method === "POST")).toHaveLength(1);
      expect(requests[requests.indexOf("POST") + 1]).toBe("GET");
    },
  );

  it("only reads status after both draft creation and its confirmation fail", async () => {
    let posts = 0;
    let unavailable = false;
    let statusChecks = 0;
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url === `${path}/schema`)
        return response(config, 200, { schema_version: 2, fields: [] });
      if (config.url === `${path}/analyses`) {
        if (++posts === 1) {
          unavailable = true;
          throw new AxiosError("Response lost", "ERR_NETWORK", config);
        }
        return response(config, 202, {
          analysis_id: "new-draft",
          job_id: "analysis-job",
        });
      }
      expect(config.url).toBe(path);
      if (posts > 0) statusChecks++;
      if (unavailable)
        throw new AxiosError("Status unavailable", "ERR_NETWORK", config);
      return response(config, 200, current);
    });
    render(<QueryProvider>{collectionSettings}</QueryProvider>);
    const start = await screen.findByRole("button", { name: "Start changes" });
    await waitFor(() => expect(start).toBeEnabled());
    fireEvent.click(start);
    const check = await screen.findByRole("button", {
      name: "Check for draft",
    });
    fireEvent.click(check);
    await waitFor(() => expect(statusChecks).toBe(2));
    await waitFor(() =>
      expect(
        screen.getByRole("button", { name: "Check for draft" }),
      ).toBeEnabled(),
    );
    expect(posts).toBe(1);
    expect(navigator.push).not.toHaveBeenCalled();

    unavailable = false;
    fireEvent.click(screen.getByRole("button", { name: "Check for draft" }));
    expect(await screen.findByText("There is no current draft.")).toBeVisible();
    expect(posts).toBe(1);
    fireEvent.click(screen.getByRole("button", { name: "Start changes" }));
    await waitFor(() =>
      expect(navigator.push).toHaveBeenCalledWith(
        "/projects/project/analyses/new-draft",
      ),
    );
    expect(posts).toBe(2);
  });

  it.each(["DELETING", "DELETE_FAILED", null])(
    "returns to the dashboard entry after a lost deletion response and observed status %s",
    async (status) => {
      const requests: string[] = [];
      adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
        if (config.method === "delete") {
          requests.push("delete");
          throw new AxiosError("Connection lost", "ERR_NETWORK", config);
        }
        if (config.url === "/control/v1/projects") {
          requests.push("list");
          return response(config, 200, {
            projects: status
              ? [{ project_id: "project", name: current.name, status }]
              : [],
          });
        }
        expect(config.url).toBe(path);
        return response(config, 200, current);
      });
      render(<QueryProvider>{settings}</QueryProvider>);
      fireEvent.click(await findEnabledDeleteButton());
      const dialog = await screen.findByRole("alertdialog");
      fireEvent.click(
        within(dialog).getByRole("button", { name: "Delete project" }),
      );
      await waitFor(() =>
        expect(navigator.replace).toHaveBeenCalledExactlyOnceWith("/dashboard"),
      );
      expect(requests).toEqual(["delete", "list"]);
    },
  );

  it("requires a new status read before allowing another deletion after an uncertain result", async () => {
    let reads = 0;
    let deletes = 0;
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.method === "delete") {
        deletes++;
        if (deletes === 1)
          throw new AxiosError("Read timed out", "ECONNABORTED", config);
        return response(config, 202, { job_id: "delete-job" });
      }
      if (config.url === "/control/v1/projects") {
        reads++;
        if (reads === 1)
          throw new AxiosError("Connection lost", "ERR_NETWORK", config);
        return response(config, 200, { projects: [current] });
      }
      expect(config.url).toBe(path);
      return response(config, 200, current);
    });
    render(<QueryProvider>{settings}</QueryProvider>);
    const open = await findEnabledDeleteButton();
    fireEvent.click(open);
    let dialog = await screen.findByRole("alertdialog");
    fireEvent.click(
      within(dialog).getByRole("button", { name: "Delete project" }),
    );
    const check = await within(dialog).findByRole("button", {
      name: "Check project status",
    });
    expect(check).toBeEnabled();
    expect(deletes).toBe(1);
    expect(reads).toBe(1);
    fireEvent.click(within(dialog).getByRole("button", { name: "Cancel" }));
    fireEvent.click(open);
    dialog = await screen.findByRole("alertdialog");
    fireEvent.click(
      within(dialog).getByRole("button", { name: "Check project status" }),
    );
    await within(dialog).findByText(/project is still listed as available/i);
    expect(deletes).toBe(1);
    expect(reads).toBe(2);
    fireEvent.click(
      within(dialog).getByRole("button", { name: "Delete project" }),
    );
    await waitFor(() =>
      expect(navigator.replace).toHaveBeenCalledWith("/dashboard"),
    );
    expect(deletes).toBe(2);
  });

  it("opens a source-change draft before registering a source", async () => {
    adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
      if (config.url === `${path}/analyses`) {
        expect(JSON.parse(String(config.data))).toEqual({
          project_source_ids: [],
          mode: "source_attachment",
        });
        return response(config, 202, {
          analysis_id: "draft",
          job_id: "source-edit",
        });
      }
      expect(config.url).toBe(path);
      return response(config, 200, current);
    });
    render(<QueryProvider>{settingsWithSource}</QueryProvider>);
    fireEvent.click(
      await waitFor(() => {
        const button = screen.getByRole("button", { name: "Manage sources" });
        expect(button).toBeEnabled();
        return button;
      }),
    );
    await waitFor(() =>
      expect(navigator.push).toHaveBeenCalledWith(
        "/projects/project/analyses/draft?source=source",
      ),
    );
  });
  it.each(["draft", "delete"] as const)(
    "does not navigate when a %s request is accepted after the settings page unmounts",
    async (action) => {
      const release = Promise.withResolvers<void>();
      const sent = vi.fn();
      adapter.mockImplementation(async (config: InternalAxiosRequestConfig) => {
        if (config.url === `${path}/schema`)
          return response(config, 200, { schema_version: 2, fields: [] });
        if (config.url === `${path}/analyses` || config.method === "delete") {
          sent();
          await release.promise;
          return response(
            config,
            202,
            action === "draft"
              ? { analysis_id: "late-draft", job_id: "analysis-job" }
              : { job_id: "delete-job" },
          );
        }
        expect(config.url).toBe(path);
        return response(config, 200, current);
      });
      const view = render(
        <QueryProvider>
          {action === "draft" ? collectionSettings : settings}
        </QueryProvider>,
      );
      if (action === "draft") {
        const button = await screen.findByRole("button", {
          name: "Start changes",
        });
        await waitFor(() => expect(button).toBeEnabled());
        fireEvent.click(button);
      } else {
        fireEvent.click(await findEnabledDeleteButton());
        const dialog = await screen.findByRole("alertdialog");
        fireEvent.click(
          within(dialog).getByRole("button", { name: "Delete project" }),
        );
      }
      await waitFor(() => expect(sent).toHaveBeenCalledOnce());
      view.rerender(<h1>Another page</h1>);
      expect(
        screen.getByRole("heading", { name: "Another page" }),
      ).toBeVisible();
      expect(navigator.push).not.toHaveBeenCalled();
      expect(navigator.replace).not.toHaveBeenCalled();
      await act(async () => {
        release.resolve();
      });
      expect(navigator.push).not.toHaveBeenCalled();
      expect(navigator.replace).not.toHaveBeenCalled();
    },
  );
});
