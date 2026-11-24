import { createCollectionService } from "@/features/projects/services/collectionService";
import { createProjectService } from "@/features/projects/services/projectService";
import { AxiosError, type InternalAxiosRequestConfig } from "axios";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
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
import CollectionSettingsPage from "@/app/projects/[projectId]/collection-settings/page";
import ProjectSettingsPage from "@/app/projects/[projectId]/settings/page";

const { adapter, navigator } = vi.hoisted(() => ({
  adapter: vi.fn(),
  navigator: { push: vi.fn(), replace: vi.fn() },
}));
vi.mock("next/navigation", () => ({ useRouter: () => navigator }));
vi.mock("@/features/projects/model/collectionServices", () => ({
  useCollectionService: () =>
    createCollectionService(createApiClient({ adapter })),
}));
vi.mock("@/features/projects/model/projectServices", () => ({
  useProjectService: () => createProjectService(createApiClient({ adapter })),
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
    fireEvent.click(
      await screen.findByRole("button", { name: "Delete project" }),
    );
    fireEvent.click(
      within(await screen.findByRole("alertdialog")).getByRole("button", {
        name: "Delete project",
      }),
    );
    await waitFor(() =>
      expect(navigator.replace).toHaveBeenCalledExactlyOnceWith("/projects"),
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
      expect(navigator.replace).toHaveBeenCalledWith("/projects"),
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
      const enter = await screen.findByRole("button", {
        name: collection ? "Start changes" : "Manage sources",
      });
      await waitFor(() => expect(enter).toBeEnabled());
      fireEvent.click(enter);
      await waitFor(() =>
        expect(navigator.push).toHaveBeenCalledWith(
          `/projects/project/analyses/accepted-draft${collection ? "" : "?manage=sources&source=source"}`,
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
    "returns to the owner list after a lost deletion response and observed status %s",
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
      fireEvent.click(
        await screen.findByRole("button", { name: "Delete project" }),
      );
      const dialog = await screen.findByRole("alertdialog");
      fireEvent.click(
        within(dialog).getByRole("button", { name: "Delete project" }),
      );
      await waitFor(() =>
        expect(navigator.replace).toHaveBeenCalledExactlyOnceWith("/projects"),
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
    const open = await screen.findByRole("button", { name: "Delete project" });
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
      expect(navigator.replace).toHaveBeenCalledWith("/projects"),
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
      await screen.findByRole("button", { name: "Manage sources" }),
    );
    await waitFor(() =>
      expect(navigator.push).toHaveBeenCalledWith(
        "/projects/project/analyses/draft?manage=sources&source=source",
      ),
    );
  });
});
